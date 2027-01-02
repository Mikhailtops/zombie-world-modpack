package dev.zombieworld.pda;

import dev.zombieworld.blocks.RadioTowerData;
import dev.zombieworld.economy.MarketEconomy;
import dev.zombieworld.events.EventData;
import dev.zombieworld.events.EventManager;
import dev.zombieworld.events.EventType;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.factions.TrustTier;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncPdaStatePacket;
import dev.zombieworld.net.SyncPdaStatePacket.Signal;
import dev.zombieworld.net.SyncEventZonesPacket;
import dev.zombieworld.zones.ZoneManager;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.Skills;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerStartedEvent;

public final class PdaManager {
    private static final String STARTER_PDA_TAG = "zw_received_pda";
    private static final int MAX_LOG = 14;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    private static PdaManager instance;
    private final Deque<String> radioLog = new ArrayDeque<>();
    private List<MarketCatalog.Offer> market = List.of();

    private record Affinity(Faction faction, int reputation) {
        int discount() {
            return reputation >= 50 ? 20 : reputation >= 20 ? 10 : 0;
        }
    }

    public static void setInstance(PdaManager manager) {
        instance = manager;
    }

    public static PdaManager instance() {
        return instance;
    }

    public static void recordRadio(String rawMessage) {
        if (instance == null || rawMessage == null || rawMessage.isBlank()) {
            return;
        }
        String stripped = rawMessage.replaceAll("§[0-9a-fk-or]", "")
                .replace("[Метка на карту]", "")
                .trim();
        if (stripped.isEmpty()) {
            return;
        }
        if (stripped.length() > 96) {
            stripped = stripped.substring(0, 93) + "...";
        }
        String stamped = "[" + LocalTime.now().format(CLOCK) + "] " + stripped;
        synchronized (instance.radioLog) {
            instance.radioLog.addFirst(stamped);
            while (instance.radioLog.size() > MAX_LOG) {
                instance.radioLog.removeLast();
            }
        }
    }

    public void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var pdata = player.getPersistentData();
        var persisted = pdata.getCompound(ServerPlayer.PERSISTED_NBT_TAG);
        if (!persisted.getBoolean(STARTER_PDA_TAG)) {
            persisted.putBoolean(STARTER_PDA_TAG, true);
            pdata.put(ServerPlayer.PERSISTED_NBT_TAG, persisted);
            ItemStack pda = new ItemStack(ModItems.PDA.get(), 1);
            if (!player.getInventory().add(pda)) {
                player.drop(pda, false);
            }
            player.sendSystemMessage(Component.literal("§a[104.2 FM] §fВам выдан §aПолевой КПК§f. Для заказа нужна база или радиовышка."));
        }
    }

    public void serverStarted(ServerStartedEvent event) {
        market = MarketCatalog.load();
        radioLog.clear();
    }

    public int reloadMarket() {
        var loaded = MarketCatalog.load();
        if (loaded.isEmpty()) {
            return 0;
        }
        market = loaded;
        return market.size();
    }

    public void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zwpda").requires(source -> source.hasPermission(2))
                .then(Commands.literal("reload").executes(ctx -> {
                    int count = reloadMarket();
                    if (count == 0) {
                        ctx.getSource().sendFailure(Component.literal("Каталог КПК не загружен."));
                        return 0;
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Каталог КПК обновлён. Товаров — " + count), false);
                    return count;
                })));
    }

    private Affinity affinity(ServerPlayer player) {
        FactionData data = FactionData.get(player.server);
        Faction best = Faction.OPLOT;
        int score = data.getPlayerScore(player, best);
        for (Faction faction : List.of(Faction.KORDON, Faction.STERVYATNIKI)) {
            int candidate = data.getPlayerScore(player, faction);
            if (candidate > score) {
                best = faction;
                score = candidate;
            }
        }
        return new Affinity(best, score);
    }

    public Signal signal(ServerLevel level, BlockPos pos) {
        return signal(level, pos, null);
    }

    private Signal signal(ServerLevel level, BlockPos pos, ServerPlayer viewer) {
        if (ZoneManager.isSafe(level, pos)) {
            return Signal.BASE;
        }
        return RadioTowerData.covers(level, pos, viewer) ? Signal.TOWER : Signal.NONE;
    }

    private static int deliveryMarkup(ServerPlayer player, Signal signal) {
        return Math.max(0, MarketEconomy.deliveryMarkup(signal == Signal.TOWER)
                - (Skills.level(player, SkillBranch.ENGINEER) >= 8 ? 6 : 0));
    }

    private int quote(ServerPlayer player, MarketCatalog.Offer offer, Affinity affinity, Signal signal) {
        if (signal == Signal.NONE) {
            return 0;
        }
        int price = MarketEconomy.price(player.server, affinity.faction(), offer.itemId(), offer.basePrice(),
                false, 100 - affinity.discount(), deliveryMarkup(player, signal));
        return Skills.level(player, SkillBranch.ENGINEER) >= 8 ? Math.max(offer.basePrice(), price) : price;
    }

    private static boolean hasPda(ServerPlayer player) {
        return player.getInventory().contains(new ItemStack(ModItems.PDA.get()));
    }

    public void sendState(ServerPlayer player, boolean openScreen) {
        if (!openScreen && !hasPda(player)) {
            return;
        }
        MinecraftServer server = player.server;
        ServerLevel city = server.getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION, ZoneManager.CITY_ID));
        boolean inCity = player.serverLevel().dimension().location().equals(ZoneManager.CITY_ID);
        String zoneName = "Вне города";
        String zoneTierId = "none";
        Signal signal = signal(player.serverLevel(), player.blockPosition(), player);
        if (inCity && ZoneManager.instance() != null) {
            var rz = ZoneManager.instance().resolve(server, player.getBlockX(), player.getBlockZ());
            zoneName = rz.name();
            zoneTierId = rz.tier().id();
        }
        long balance = WalletItem.totalPlayerBalance(player);
        Affinity affinity = affinity(player);
        int markup = signal == Signal.NONE ? 0 : deliveryMarkup(player, signal);

        long now = city == null ? 0L : city.getGameTime();
        List<SyncPdaStatePacket.EventInfo> events = new ArrayList<>();
        for (EventData.ActiveEvent ev : EventData.get(server).active()) {
            String status;
            int eventState;
            int secondsLeft;
            if (ev.phase == EventData.Phase.WARNING) {
                eventState = SyncEventZonesPacket.STATE_WARNING;
                status = "Скоро";
                secondsLeft = (int) Math.max(0, (ev.triggerGameTime - now) / 20L);
            } else if (ev.type == EventType.AIRDROP && !ev.landed) {
                eventState = SyncEventZonesPacket.STATE_LOCKED;
                status = "Снижается";
                secondsLeft = 0;
            } else if (ev.guardLocked() && ev.guardsRemaining() > 0) {
                eventState = SyncEventZonesPacket.STATE_LOCKED;
                status = "Охрана: " + ev.guardsRemaining();
                secondsLeft = (int) Math.max(0, (ev.unlockGameTime - now) / 20L);
            } else if (now < ev.unlockGameTime) {
                eventState = SyncEventZonesPacket.STATE_LOCKED;
                status = "Заблокирован";
                secondsLeft = (int) Math.max(0, (ev.unlockGameTime - now) / 20L);
            } else if (ev.type == EventType.WAVE || ev.type == EventType.HORDE) {
                eventState = SyncEventZonesPacket.STATE_SIREN;
                status = "Волна " + ev.wavesSpawned + "/" + ev.totalWaves();
                secondsLeft = (int) Math.max(0, (ev.expireGameTime - now) / 20L);
            } else {
                eventState = SyncEventZonesPacket.STATE_UNLOCKED;
                status = "Активен";
                secondsLeft = (int) Math.max(0, (ev.expireGameTime - now) / 20L);
            }
            BlockPos showPos = ev.phase == EventData.Phase.WARNING
                    ? new BlockPos(ev.approxX, ev.pos.getY(), ev.approxZ)
                    : ev.pos;
            events.add(new SyncPdaStatePacket.EventInfo(
                    ev.id, ev.type.id(), ev.label(), ev.eventClass, eventState,
                    status, secondsLeft, showPos.getX(), showPos.getY(), showPos.getZ()));
        }

        FactionData fd = FactionData.get(server);
        List<SyncPdaStatePacket.FactionInfo> factions = new ArrayList<>();
        for (Faction f : Faction.values()) {
            int score = fd.getPlayerScore(player, f);
            factions.add(new SyncPdaStatePacket.FactionInfo(
                    f.id(), f.displayName(), score, TrustTier.fromScore(score).displayName()));
        }

        List<SyncPdaStatePacket.OfferInfo> offers = new ArrayList<>();
        for (var offer : market) {
            int price = quote(player, offer, affinity, signal);
            int reference = MarketEconomy.priceAt(server, offer.itemId(), offer.basePrice(),
                    false, 100 - affinity.discount(), markup, 0);
            offers.add(new SyncPdaStatePacket.OfferInfo(offer.id(), offer.title(), offer.category(), price,
                    signal == Signal.NONE ? "" : MarketEconomy.trend(price, reference), affinity.reputation() >= offer.minRep()));
        }
        // Paid cinematic airstrike service right inside "Спецзаказы" ($1000 from base, $1150 via tower)
        int strikePrice = signal == Signal.NONE ? 0 : (signal == Signal.TOWER ? 1150 : 1000);
        offers.add(new SyncPdaStatePacket.OfferInfo("pda_airstrike", "Авиаудар (наводка)", "Спецзаказы",
                strikePrice, signal == Signal.TOWER ? "Вышка" : "", true));

        List<String> logs;
        synchronized (radioLog) {
            logs = new ArrayList<>(radioLog);
        }

        ModNetwork.sendPdaState(player, new SyncPdaStatePacket(
                openScreen, signal, zoneName, zoneTierId, balance, affinity.discount(),
                events, factions, offers, logs));
    }

    public void handleOrder(ServerPlayer player, String offerId, int qty, int shownPrice) {
        if (!player.isAlive() || player.isSpectator() || !hasPda(player)) {
            return;
        }
        Signal signal = signal(player.serverLevel(), player.blockPosition(), player);
        if (signal == Signal.NONE) {
            player.displayClientMessage(Component.literal("§c[КПК] Нет сигнала — найдите базу или радиовышку"), true);
            sendState(player, false);
            return;
        }
        if ("pda_airstrike".equals(offerId)) {
            int strikePrice = signal == Signal.TOWER ? 1150 : 1000;
            if (shownPrice != strikePrice) {
                player.displayClientMessage(Component.literal("§e[КПК] Цена авиаудара обновилась: $" + strikePrice), true);
                sendState(player, false);
                return;
            }
            var abilities = dev.zombieworld.abilities.AbilityManager.get(player.server);
            if (!abilities.canCallPdaStrike(player)) {
                sendState(player, false);
                return;
            }
            if (ZoneManager.isSafe(player.serverLevel(), dev.zombieworld.abilities.AirstrikeManager.findTarget(player))) {
                player.displayClientMessage(Component.literal("§c[Авиаудар] Запрещён внутри безопасной зоны!"), true);
                sendState(player, false);
                return;
            }
            if (!WalletItem.chargePlayer(player, strikePrice)) {
                player.displayClientMessage(Component.literal("§c[КПК] Недостаточно средств! Нужно $" + strikePrice + "."), true);
                player.playNotifySound(SoundEvents.NOTE_BLOCK_BASS.get(), SoundSource.PLAYERS, 0.8f, 0.6f);
                sendState(player, false);
                return;
            }
            if (!abilities.triggerPdaStrike(player)) {
                WalletItem.creditPlayer(player, strikePrice);
                sendState(player, false);
                return;
            }
            player.sendSystemMessage(Component.literal("§6[104.2 FM] §fОплачен §cавиаудар§f (§a$" + strikePrice + "§f)."));
            sendState(player, false);
            return;
        }
        MarketCatalog.Offer offer = market.stream().filter(row -> row.id().equals(offerId)).findFirst().orElse(null);
        if (offer == null || qty < 1 || qty > 10) {
            sendState(player, false);
            return;
        }
        Affinity affinity = affinity(player);
        if (affinity.reputation() < offer.minRep()) {
            player.displayClientMessage(Component.literal("§c[КПК] Недостаточно репутации для заказа."), true);
            sendState(player, false);
            return;
        }
        int unitPrice = quote(player, offer, affinity, signal);
        if (shownPrice != unitPrice) {
            player.displayClientMessage(Component.literal("§e[КПК] Цена изменилась. Проверьте предложение."), true);
            sendState(player, false);
            return;
        }
        long totalPrice = (long) unitPrice * qty;
        if (!WalletItem.chargePlayer(player, totalPrice)) {
            player.displayClientMessage(Component.literal("§c[КПК] Недостаточно средств! Нужно $" + totalPrice + "."), true);
            player.playNotifySound(SoundEvents.NOTE_BLOCK_BASS.get(), SoundSource.PLAYERS, 0.8f, 0.6f);
            sendState(player, false);
            return;
        }
        ItemStack unit = offer.stack();
        List<ItemStack> cargo = new ArrayList<>();
        int totalItems = unit.getCount() * qty;
        MarketEconomy.recordTrade(player.server, affinity.faction(), offer.itemId(), false, totalItems);
        appendCargo(cargo, unit, totalItems);
        for (ItemStack extra : offer.extraStacks()) {
            appendCargo(cargo, extra, extra.getCount() * qty);
        }
        String label = qty > 1 ? (offer.title() + " ×" + qty) : offer.title();
        EventManager evm = EventManager.instance();
        boolean deliveredByDrop = evm != null && evm.spawnMarketDrop(player.serverLevel(), player, cargo, label);
        if (!deliveredByDrop) {
            for (ItemStack part : cargo) {
                if (!player.getInventory().add(part)) {
                    player.drop(part, false);
                }
            }
        }
        player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.8f, 1.25f);
        player.sendSystemMessage(Component.literal("§a[104.2 FM] §fЗаказ «" + label + "» оплачен ($"
                + totalPrice + (deliveredByDrop ? "). Мини-аирдроп сбрасывается рядом!" : "). Предметы выданы на месте.")));
        recordRadio("Заказ " + player.getGameProfile().getName() + ": " + label + " ($" + totalPrice + ")");
        sendState(player, false);
    }

    private static void appendCargo(List<ItemStack> cargo, ItemStack unit, int totalItems) {
        int maxStack = Math.max(1, unit.getMaxStackSize());
        int remaining = totalItems;
        while (remaining > 0) {
            int take = Math.min(maxStack, remaining);
            ItemStack part = unit.copy();
            part.setCount(take);
            cargo.add(part);
            remaining -= take;
        }
    }
}
