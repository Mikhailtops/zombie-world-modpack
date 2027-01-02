package dev.zombieworld.economy;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.pda.PdaManager;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.loading.FMLPaths;

public final class MarketEconomy {
    private static final String NAME = "zombieworld_market";
    private static Settings settings = new Settings();
    private record Key(String scope, ResourceLocation item) {}

    private static final class Settings {
        boolean enabled = true;
        double maxBuyIncreasePercent = 40;
        double maxBuyDiscountPercent = 20;
        double maxSellIncreasePercent = 25;
        double maxSellDropPercent = 40;
        double maxSellToBuyRatio = 0.8;
        int pdaDeliveryMarkupPercent = 45;
        int pdaTowerExtraMarkupPercent = 15;
        double defaultBuyPressurePerUnit = 0.035;
        double defaultSellPressurePerUnit = 0.045;
        Map<String, Double> fastSaturationItems = Map.of();
        int recoveryIntervalMinutes = 15;
        double recoveryStep = 0.12;
        String scope = "per_faction";
        Bulletins radioMarketEvents = new Bulletins();
    }

    private static final class Bulletins {
        boolean enabled = true;
        int intervalMinMinutes = 45;
        int intervalMaxMinutes = 75;
        int durationMinutes = 20;
        double bonusPercent = 25;
    }

    private static final class State extends SavedData {
        final Map<Key, Double> pressure = new HashMap<>();
        long nextRecovery;
        long nextBulletin;
        long bonusUntil;
        ResourceLocation featured;
        int revision;

        void changed() {
            revision++;
            setDirty();
        }

        static State load(CompoundTag root) {
            var state = new State();
            state.nextRecovery = root.getLong("nextRecovery");
            state.nextBulletin = root.getLong("nextBulletin");
            state.bonusUntil = root.getLong("bonusUntil");
            state.featured = root.contains("featured", Tag.TAG_STRING) ? ResourceLocation.tryParse(root.getString("featured")) : null;
            for (Tag entry : root.getList("pressure", Tag.TAG_COMPOUND)) {
                var row = (CompoundTag) entry;
                var item = ResourceLocation.tryParse(row.getString("item"));
                double value = row.getDouble("value");
                if (item != null && Double.isFinite(value) && value != 0) {
                    state.pressure.put(new Key(row.getString("scope"), item), Mth.clamp(value, -1, 1));
                }
            }
            return state;
        }

        @Override
        public CompoundTag save(CompoundTag root) {
            root.putLong("nextRecovery", nextRecovery);
            root.putLong("nextBulletin", nextBulletin);
            root.putLong("bonusUntil", bonusUntil);
            if (featured != null) {
                root.putString("featured", featured.toString());
            }
            var entries = new ListTag();
            pressure.forEach((key, value) -> {
                var row = new CompoundTag();
                row.putString("scope", key.scope());
                row.putString("item", key.item().toString());
                row.putDouble("value", value);
                entries.add(row);
            });
            root.put("pressure", entries);
            return root;
        }
    }

    private MarketEconomy() {}

    private static State state(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(State::load, State::new, NAME);
    }

    private static Key key(Faction faction, ResourceLocation item) {
        return new Key("global".equalsIgnoreCase(settings.scope) ? "global" : faction.id(), item);
    }

    public static void start(ServerStartedEvent event) {
        reload(event.getServer());
    }

    public static void reload(MinecraftServer server) {
        var path = FMLPaths.CONFIGDIR.get().resolve("zombieworld-economy.json");
        settings = new Settings();
        try (var reader = Files.newBufferedReader(path)) {
            Settings loaded = new Gson().fromJson(reader, Settings.class);
            if (loaded != null) {
                settings = loaded;
            }
            LogUtils.getLogger().info("Loaded zombieworld-economy.json (scope: {}).", settings.scope);
        } catch (Exception invalid) {
            LogUtils.getLogger().warn("Using default market settings: {}", invalid.toString());
        }
        state(server);
    }

    public static int revision(MinecraftServer server) {
        return state(server).revision;
    }

    public static int deliveryMarkup(boolean tower) {
        return Mth.clamp(settings.pdaDeliveryMarkupPercent, 0, 1000)
                + (tower ? Mth.clamp(settings.pdaTowerExtraMarkupPercent, 0, 1000) : 0);
    }

    public static double sellRatio() {
        return bound(settings.maxSellToBuyRatio, 1, 0.8);
    }

    public static double pressure(MinecraftServer server, Faction faction, ResourceLocation item) {
        return settings.enabled ? state(server).pressure.getOrDefault(key(faction, item), 0.0) : 0.0;
    }

    public static int price(MinecraftServer server, Faction faction, ResourceLocation item, int basePrice,
                            boolean selling, int reputationPercent, int deliveryMarkup) {
        return priceAt(server, item, basePrice, selling, reputationPercent, deliveryMarkup,
                pressure(server, faction, item));
    }

    public static int priceAt(MinecraftServer server, ResourceLocation item, int basePrice, boolean selling,
                              int reputationPercent, int deliveryMarkup, double pressure) {
        double limit = selling
                ? pressure < 0 ? bound(settings.maxSellDropPercent, 100, 40) : bound(settings.maxSellIncreasePercent, 1000, 25)
                : pressure < 0 ? bound(settings.maxBuyDiscountPercent, 100, 20) : bound(settings.maxBuyIncreasePercent, 1000, 40);
        double change = pressure * limit;
        var state = state(server);
        var radio = settings.radioMarketEvents;
        double bonus = selling && settings.enabled && radio != null && radio.enabled && item.equals(state.featured)
                && server.overworld().getGameTime() < state.bonusUntil ? bound(radio.bonusPercent, 1000, 25) : 0;
        double price = basePrice * (1 + change / 100) * (1 + bonus / 100)
                * (selling ? 1 : reputationPercent / 100.0 * (1 + deliveryMarkup / 100.0));
        return (int) Math.max(1, Math.min(100_000_000, Math.round(price)));
    }

    public static String trend(int price, int reference) {
        int percent = (int) Math.round((price / (double) reference - 1) * 100);
        return percent == 0 ? "" : (percent > 0 ? "▲ +" + percent : "▼ −" + -percent) + "%";
    }

    public static double afterTrade(MinecraftServer server, Faction faction, ResourceLocation item, boolean selling, int units) {
        double weight = selling ? bound(settings.defaultSellPressurePerUnit, 1, 0.045)
                : bound(settings.defaultBuyPressurePerUnit, 1, 0.035);
        if (selling && settings.fastSaturationItems != null) {
            Double extra = settings.fastSaturationItems.get(item.toString());
            if (extra != null) {
                weight += bound(extra, 1, 0);
            }
        }
        return settings.enabled ? Mth.clamp(pressure(server, faction, item) + (selling ? -1 : 1) * weight * units, -1, 1) : 0;
    }

    public static void recordTrade(MinecraftServer server, Faction faction, ResourceLocation item, boolean selling, int units) {
        double next = afterTrade(server, faction, item, selling, units);
        var state = state(server);
        var key = key(faction, item);
        double previous = state.pressure.getOrDefault(key, 0.0);
        if (settings.enabled && previous != next) {
            if (next == 0) {
                state.pressure.remove(key);
            } else {
                state.pressure.put(key, next);
            }
            state.changed();
        }
    }

    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % 20 != 0 || !settings.enabled) {
            return;
        }
        var server = event.getServer();
        var state = state(server);
        long now = server.overworld().getGameTime();
        long interval = minutes(settings.recoveryIntervalMinutes);
        if (state.nextRecovery == 0) {
            state.nextRecovery = now + interval;
            state.setDirty();
        } else if (now >= state.nextRecovery) {
            long elapsed = (now - state.nextRecovery) / interval + 1;
            state.nextRecovery += interval * elapsed;
            double step = elapsed * bound(settings.recoveryStep, 1, 0.12);
            if (!state.pressure.isEmpty() && step > 0) {
                state.pressure.replaceAll((key, value) -> Math.copySign(Math.max(0, Math.abs(value) - step), value));
                state.pressure.values().removeIf(value -> value == 0);
                state.changed();
            } else {
                state.setDirty();
            }
        }
        tickBulletin(server, state, now);
    }

    private static void tickBulletin(MinecraftServer server, State state, long now) {
        var radio = settings.radioMarketEvents;
        if (state.featured != null && now >= state.bonusUntil) {
            state.featured = null;
            state.changed();
        }
        if (radio == null || !radio.enabled || state.featured != null || now < state.nextBulletin) {
            return;
        }
        var random = server.overworld().random;
        boolean scheduled = state.nextBulletin != 0;
        long min = minutes(radio.intervalMinMinutes);
        long max = Math.max(min, minutes(radio.intervalMaxMinutes));
        state.nextBulletin = now + random.nextInt((int) (max - min + 1)) + min;
        state.setDirty();
        if (!scheduled || state.pressure.isEmpty() || server.getPlayerList().getPlayerCount() == 0) {
            return;
        }
        // On a new world, wait the configured interval before the first bulletin.
        List<ResourceLocation> items = state.pressure.keySet().stream().map(Key::item).distinct().toList();
        state.featured = items.get(random.nextInt(items.size()));
        state.bonusUntil = now + minutes(radio.durationMinutes);
        state.changed();
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(state.featured);
        var message = Component.literal("§6[104.2 FM] §fСпрос на ").append(item.getDescription())
                .append(" вырос. Скупка +").append(String.valueOf(Math.round(bound(radio.bonusPercent, 1000, 25))))
                .append("% на " + minutes(radio.durationMinutes) / 1200 + " мин.");
        PdaManager.recordRadio(message.getString());
        server.getPlayerList().broadcastSystemMessage(message, false);
        server.sendSystemMessage(message);
    }

    private static double bound(double value, double max, double fallback) {
        return Double.isFinite(value) ? Mth.clamp(value, 0, max) : fallback;
    }

    private static long minutes(int minutes) {
        return 1200L * Mth.clamp(minutes, 1, 525_600);
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zweconomy").requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> {
                    var state = state(ctx.getSource().getServer());
                    ctx.getSource().sendSuccess(() -> Component.literal("Экономика "
                            + (settings.enabled ? "включена" : "выключена") + " (" + settings.scope
                            + "), позиций с давлением — " + state.pressure.size()
                            + (state.featured == null ? "" : ", сводка — " + state.featured)), false);
                    return 1;
                }))
                .then(Commands.literal("reset").executes(ctx -> {
                    var state = state(ctx.getSource().getServer());
                    state.pressure.clear();
                    state.featured = null;
                    state.bonusUntil = 0;
                    state.nextRecovery = 0;
                    state.nextBulletin = 0;
                    state.changed();
                    ctx.getSource().sendSuccess(() -> Component.literal("Давление рынка и временный бонус сброшены."), false);
                    return 1;
                })));
    }
}
