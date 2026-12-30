package dev.zombieworld.quests;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.factions.FactionNpcs;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.zones.ZoneManager;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.loading.FMLPaths;

public final class ContractManager extends SavedData {
    private static final String DATA_NAME = "zombieworld_contracts";
    private static final Random RANDOM = new Random();
    private static Map<Faction, List<Template>> TEMPLATES = new EnumMap<>(Faction.class);

    public record Template(String id, String factionId, String type, String title,
                           String target, int goal, int rewardCash, int rewardRep) {}

    private record Active(String id, String factionId, String type, String title,
                          String target, int goal, int progress, int rewardCash, int rewardRep) {}

    private record QuestFile(List<Template> contracts) {}

    private final Map<UUID, Active> active = new HashMap<>();

    public static ContractManager get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                ContractManager::load, ContractManager::new, DATA_NAME);
    }

    public static void serverStarted(ServerStartedEvent event) {
        TEMPLATES = loadTemplates();
    }

    private static Map<Faction, List<Template>> loadTemplates() {
        Map<Faction, List<Template>> out = new EnumMap<>(Faction.class);
        var path = FMLPaths.CONFIGDIR.get().resolve("zombieworld-quests.json");
        try (var reader = Files.newBufferedReader(path)) {
            QuestFile file = new Gson().fromJson(reader, QuestFile.class);
            if (file != null && file.contracts() != null) {
                for (Template t : file.contracts()) {
                    Faction f = t.factionId() == null ? null : Faction.byId(t.factionId());
                    if (f != null && t.goal() > 0 && t.rewardCash() >= 0 && t.rewardRep() >= 0) {
                        out.computeIfAbsent(f, k -> new ArrayList<>()).add(t);
                    }
                }
            }
            LogUtils.getLogger().info("Loaded zombieworld-quests.json: {} templates.",
                    out.values().stream().mapToInt(List::size).sum());
        } catch (Exception ex) {
            LogUtils.getLogger().warn("Cannot load zombieworld-quests.json: {}", ex.toString());
        }
        return out;
    }

    public static void register(RegisterCommandsEvent event) {
        var accept = Commands.literal("accept");
        for (Faction f : List.of(Faction.OPLOT, Faction.KORDON, Faction.STERVYATNIKI)) {
            accept.then(Commands.literal(f.id()).executes(ctx -> accept(ctx.getSource().getPlayerOrException(), f)));
        }
        event.getDispatcher().register(Commands.literal("zwquest")
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("claim").executes(ctx -> claim(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("cancel").executes(ctx -> cancel(ctx.getSource().getPlayerOrException())))
                .then(accept));
    }

    private static int accept(ServerPlayer player, Faction faction) {
        ContractManager mgr = get(player.server);
        Active cur = mgr.active.get(player.getUUID());
        if (cur != null) {
            if (cur.type().equals("DELIVER") || cur.progress() >= cur.goal()) {
                return claim(player);
            }
            player.sendSystemMessage(Component.literal("§e[Контракт] Уже активен: §f" + cur.title()
                    + " §7(" + cur.progress() + "/" + cur.goal() + "). Заверши или /zwquest cancel."));
            return 0;
        }
        List<Template> pool = TEMPLATES.getOrDefault(faction, List.of());
        if (pool.isEmpty()) {
            player.sendSystemMessage(Component.literal("§c[Контракт] Сейчас нет доступных заданий для «" + faction.displayName() + "»."));
            return 0;
        }
        Template t = pool.get(RANDOM.nextInt(pool.size()));
        mgr.active.put(player.getUUID(), new Active(t.id(), faction.id(), t.type(), t.title(),
                t.target(), t.goal(), 0, t.rewardCash(), t.rewardRep()));
        mgr.setDirty();
        player.playNotifySound(SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.8f, 1.3f);
        player.sendSystemMessage(Component.literal("§6[Контракт «" + faction.displayName() + "»] §f" + t.title()
                + " §7→ Награда: §a+$" + t.rewardCash() + " §7и §b+" + t.rewardRep() + " реп§7."));
        player.sendSystemMessage(Component.literal("§7Сдать/проверить: §f/zwquest claim §7или кнопка «Контракт» у лидера."));
        return 1;
    }

    private static int status(ServerPlayer player) {
        Active cur = get(player.server).active.get(player.getUUID());
        if (cur == null) {
            player.sendSystemMessage(Component.literal("§7[Контракт] Активного задания нет. Поговорите с Волковым, Громовым или Вороном."));
            return 0;
        }
        int shown = cur.type().equals("DELIVER") ? countItem(player, cur.target()) : cur.progress();
        player.sendSystemMessage(Component.literal("§6[Контракт] §f" + cur.title()
                + " §7— " + (shown >= cur.goal() ? "§aГОТОВО (" : "§e(") + Math.min(shown, cur.goal()) + "/" + cur.goal() + ") "
                + "§7→ §a$" + cur.rewardCash() + " §b+" + cur.rewardRep() + " реп"));
        return 1;
    }

    private static int cancel(ServerPlayer player) {
        ContractManager mgr = get(player.server);
        if (mgr.active.remove(player.getUUID()) == null) {
            player.sendSystemMessage(Component.literal("§7[Контракт] Отменять нечего."));
            return 0;
        }
        mgr.setDirty();
        player.sendSystemMessage(Component.literal("§e[Контракт] Задание отменено."));
        return 1;
    }

    private static int claim(ServerPlayer player) {
        ContractManager mgr = get(player.server);
        Active cur = mgr.active.get(player.getUUID());
        if (cur == null) {
            player.sendSystemMessage(Component.literal("§7[Контракт] У вас нет активного задания."));
            return 0;
        }
        if (cur.type().equals("DELIVER")) {
            if (!takeItem(player, cur.target(), cur.goal())) {
                int have = countItem(player, cur.target());
                player.sendSystemMessage(Component.literal("§e[Контракт] Нужно ещё предметов по «" + cur.title()
                        + "»: §f" + have + "/" + cur.goal() + "§e."));
                return 0;
            }
        } else if (cur.progress() < cur.goal()) {
            player.sendSystemMessage(Component.literal("§e[Контракт] Ещё не выполнено: §f" + cur.title()
                    + " §7(" + cur.progress() + "/" + cur.goal() + ")."));
            return 0;
        }
        mgr.active.remove(player.getUUID());
        mgr.setDirty();
        Faction faction = Faction.byId(cur.factionId());
        WalletItem.creditPlayer(player, cur.rewardCash());
        int newRep = faction == null ? 0 : FactionData.get(player.server).addScore(player.getStringUUID(), faction, cur.rewardRep());
        player.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.9f, 1.15f);
        player.sendSystemMessage(Component.literal("§a[Контракт выполнен] §f«" + cur.title() + "» → §a+$"
                + cur.rewardCash() + " §7и §b+" + cur.rewardRep() + " реп «"
                + (faction == null ? cur.factionId() : faction.displayName()) + "» §7(" + newRep + ")."));
        return 1;
    }

    public static void onEntityDeath(LivingDeathEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player)) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (!victim.level().dimension().location().equals(ZoneManager.CITY_ID)) {
            return;
        }
        ContractManager mgr = get(player.server);
        Active cur = mgr.active.get(player.getUUID());
        if (cur == null || cur.type().equals("DELIVER") || cur.progress() >= cur.goal()) {
            return;
        }
        if (!matchesKill(victim, cur.type())) {
            return;
        }
        int next = cur.progress() + 1;
        mgr.active.put(player.getUUID(), new Active(cur.id(), cur.factionId(), cur.type(), cur.title(),
                cur.target(), cur.goal(), next, cur.rewardCash(), cur.rewardRep()));
        mgr.setDirty();
        if (next >= cur.goal()) {
            player.displayClientMessage(Component.literal("§a[Контракт готов!] §f" + cur.title() + " — сдайте: /zwquest claim"), true);
            player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.8f, 1.4f);
        } else {
            player.displayClientMessage(Component.literal("§6[Контракт] §f" + cur.title() + ": §e" + next + "/" + cur.goal()), true);
        }
    }

    private static boolean matchesKill(LivingEntity victim, String type) {
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType()).toString().toLowerCase(Locale.ROOT);
        boolean isElite = victim.getPersistentData().getBoolean("zw_elite")
                || victim.getPersistentData().getInt("zw_elite_tier") > 0;
        boolean isModdedStrong = id.contains("brute_zombie") || id.contains("sword_zombie")
                || id.contains("axe_zombie") || id.contains("runner_zombie")
                || id.contains("leaper_zombie") || id.contains("mutant_zombie");
        return switch (type) {
            case "KILL_ZOMBIE" -> victim instanceof Zombie || id.contains("zombie");
            case "KILL_ELITE" -> isElite || isModdedStrong;
            case "KILL_BD" -> victim instanceof Mob m && FactionNpcs.faction(m) == Faction.BLACK_DAWN;
            case "KILL_BANDIT" -> victim.getTags().contains("zw_roaming_bandit");
            default -> false;
        };
    }

    private static int countItem(ServerPlayer player, String itemId) {
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
        if (item == Items.AIR) {
            return 0;
        }
        int total = 0;
        for (ItemStack s : player.getInventory().items) {
            if (s.is(item)) {
                total += s.getCount();
            }
        }
        return total;
    }

    private static boolean takeItem(ServerPlayer player, String itemId, int count) {
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
        if (item == Items.AIR || countItem(player, itemId) < count) {
            return false;
        }
        var inv = player.getInventory();
        int left = count;
        for (int i = 0; i < inv.items.size() && left > 0; i++) {
            ItemStack s = inv.items.get(i);
            if (s.is(item)) {
                int take = Math.min(left, s.getCount());
                inv.removeItem(i, take);
                left -= take;
            }
        }
        inv.setChanged();
        return true;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        CompoundTag tag = new CompoundTag();
        for (var e : active.entrySet()) {
            Active a = e.getValue();
            CompoundTag t = new CompoundTag();
            t.putString("id", a.id());
            t.putString("faction", a.factionId());
            t.putString("type", a.type());
            t.putString("title", a.title());
            t.putString("target", a.target() == null ? "" : a.target());
            t.putInt("goal", a.goal());
            t.putInt("progress", a.progress());
            t.putInt("cash", a.rewardCash());
            t.putInt("rep", a.rewardRep());
            tag.put(e.getKey().toString(), t);
        }
        root.put("active", tag);
        return root;
    }

    private static ContractManager load(CompoundTag root) {
        ContractManager m = new ContractManager();
        CompoundTag tag = root.getCompound("active");
        for (String k : tag.getAllKeys()) {
            try {
                CompoundTag t = tag.getCompound(k);
                m.active.put(UUID.fromString(k), new Active(
                        t.getString("id"), t.getString("faction"), t.getString("type"), t.getString("title"),
                        t.getString("target"), t.getInt("goal"), t.getInt("progress"), t.getInt("cash"), t.getInt("rep")));
            } catch (IllegalArgumentException ignored) {}
        }
        return m;
    }
}
