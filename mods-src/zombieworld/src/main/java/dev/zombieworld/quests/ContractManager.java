package dev.zombieworld.quests;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.factions.FactionNpcs;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.net.ContractActionPacket;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncContractsPacket;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.Skills;
import dev.zombieworld.zones.ZoneManager;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    private static final List<Faction> CONTRACT_FACTIONS = List.of(Faction.OPLOT, Faction.KORDON, Faction.STERVYATNIKI);
    private static Map<Faction, List<Template>> TEMPLATES = new EnumMap<>(Faction.class);
    private static int cooldownMinutes = 30;
    private static int maxPerDayPerFaction = 3;

    public enum Difficulty {
        EASY, MEDIUM, HARD;

        static Difficulty parse(String value) {
            try {
                return value == null ? EASY : valueOf(value);
            } catch (IllegalArgumentException invalid) {
                return EASY;
            }
        }
    }

    public record Template(String id, String factionId, String type, String title,
                           String target, int goal, int rewardCash, int rewardRep, Difficulty difficulty) {}

    private record Active(String id, String factionId, String type, String title,
                          String target, int goal, int progress, int rewardCash, int rewardRep, Difficulty difficulty,
                          long acceptedAt) {}

    private record QuestFile(Integer cooldownMinutes, Integer maxPerDayPerFaction, List<Template> contracts) {}
    private record History(long day, int daily, int completedTotal, long cooldownUntil) {
        private static final History EMPTY = new History(0, 0, 0, 0);

        int completedToday() {
            return day == LocalDate.now().toEpochDay() ? daily : 0;
        }

        int cooldownSeconds() {
            return (int) Math.min(Integer.MAX_VALUE, Math.max(0, cooldownUntil - System.currentTimeMillis() + 999) / 1000);
        }
    }
    private final Map<UUID, Active> active = new HashMap<>();
    private final Map<UUID, Map<Faction, History>> history = new HashMap<>();

    public static ContractManager get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                ContractManager::load, ContractManager::new, DATA_NAME);
    }

    public static void serverStarted(ServerStartedEvent event) {
        cooldownMinutes = 30;
        maxPerDayPerFaction = 3;
        TEMPLATES = loadTemplates();
    }

    private static Map<Faction, List<Template>> loadTemplates() {
        Map<Faction, List<Template>> out = new EnumMap<>(Faction.class);
        var path = FMLPaths.CONFIGDIR.get().resolve("zombieworld-quests.json");
        try (var reader = Files.newBufferedReader(path)) {
            QuestFile file = new Gson().fromJson(reader, QuestFile.class);
            if (file != null) {
                cooldownMinutes = file.cooldownMinutes() == null ? 30 : Math.max(0, Math.min(525_600, file.cooldownMinutes()));
                maxPerDayPerFaction = file.maxPerDayPerFaction() == null ? 3 : Math.max(1, Math.min(100, file.maxPerDayPerFaction()));
            }
            if (file != null && file.contracts() != null) {
                for (Template t : file.contracts()) {
                    Faction f = t == null || t.factionId() == null ? null : Faction.byId(t.factionId());
                    if (f == null || !CONTRACT_FACTIONS.contains(f) || t.id() == null || !t.id().matches("[a-z0-9_.-]{1,48}")
                            || t.title() == null || t.title().isBlank() || t.goal() <= 0
                            || t.rewardCash() < 0 || t.rewardRep() < 0 || t.type() == null
                            || !List.of("DELIVER", "KILL_ZOMBIE", "KILL_ELITE", "KILL_BANDIT", "KILL_BD").contains(t.type())
                            || t.type().equals("DELIVER") && item(t.target()) == Items.AIR) {
                        continue;
                    }
                    var rows = out.computeIfAbsent(f, k -> new ArrayList<>());
                    if (rows.size() < 64 && rows.stream().noneMatch(row -> row.id().equals(t.id()))) {
                        rows.add(t);
                    }
                }
            }
            LogUtils.getLogger().info("Loaded zombieworld-quests.json: {} templates, cooldown {} min, {} per real day.",
                    out.values().stream().mapToInt(List::size).sum(), cooldownMinutes, maxPerDayPerFaction);
        } catch (Exception ex) {
            LogUtils.getLogger().warn("Cannot load zombieworld-quests.json: {}", ex.toString());
        }
        return out;
    }

    public static void register(RegisterCommandsEvent event) {
        var accept = Commands.literal("accept");
        var menu = Commands.literal("menu").executes(ctx -> open(ctx.getSource().getPlayerOrException(), null));
        for (Faction f : CONTRACT_FACTIONS) {
            menu.then(Commands.literal(f.id()).executes(ctx -> open(ctx.getSource().getPlayerOrException(), f)));
            accept.then(Commands.literal(f.id()).executes(ctx -> open(ctx.getSource().getPlayerOrException(), f))
                    .then(Commands.argument("id", StringArgumentType.word()).executes(ctx ->
                            accept(ctx.getSource().getPlayerOrException(), f, StringArgumentType.getString(ctx, "id")))));
        }
        event.getDispatcher().register(Commands.literal("zwquest")
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("claim").executes(ctx -> claim(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("cancel").executes(ctx -> cancel(ctx.getSource().getPlayerOrException())))
                .then(menu)
                .then(accept));
    }

    private static int open(ServerPlayer player, Faction faction) {
        if (!canUse(player)) {
            return 0;
        }
        ModNetwork.sendContracts(player, get(player.server).snapshot(player, true, faction));
        return 1;
    }

    private static boolean canUse(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator();
    }

    public static void handleAction(ServerPlayer player, ContractActionPacket packet) {
        if (!canUse(player)) {
            return;
        }
        Faction faction = Faction.byId(packet.faction());
        if (packet.action() == ContractActionPacket.Action.OPEN) {
            open(player, faction);
            return;
        }
        switch (packet.action()) {
            case ACCEPT -> {
                if (faction != null && CONTRACT_FACTIONS.contains(faction)) {
                    accept(player, faction, packet.id());
                }
            }
            case CLAIM -> claim(player);
            case CANCEL -> cancel(player);
            case REFRESH, OPEN -> {}
        }
        ModNetwork.sendContracts(player, get(player.server).snapshot(player, false, null));
    }

    private History history(UUID player, Faction faction) {
        return faction == null ? History.EMPTY : history.getOrDefault(player, Map.of()).getOrDefault(faction, History.EMPTY);
    }

    public int completedTotal(UUID player, Faction faction) {
        return history(player, faction).completedTotal();
    }

    private static int accept(ServerPlayer player, Faction faction, String id) {
        if (!canUse(player)) {
            return 0;
        }
        ContractManager mgr = get(player.server);
        Active cur = mgr.active.get(player.getUUID());
        if (cur != null) {
            player.sendSystemMessage(Component.literal("§e[Контракт] Уже активен: §f" + cur.title()
                    + " §7(" + cur.progress() + "/" + cur.goal() + "). Заверши или /zwquest cancel."));
            return 0;
        }
        History history = mgr.history(player.getUUID(), faction);
        if (atDailyLimit(player, history) || history.cooldownSeconds() > 0) {
            player.sendSystemMessage(Component.literal("§e[Контракт] "
                    + (atDailyLimit(player, history) ? "Дневной лимит исчерпан."
                    : "Перезарядка: " + history.cooldownSeconds() + " с.")));
            return 0;
        }
        Template t = TEMPLATES.getOrDefault(faction, List.of()).stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
        if (t == null) {
            player.sendSystemMessage(Component.literal("§c[Контракт] Сейчас нет доступных заданий для «" + faction.displayName() + "»."));
            return 0;
        }
        mgr.active.put(player.getUUID(), new Active(t.id(), faction.id(), t.type(), t.title(),
                t.target(), t.goal(), 0, t.rewardCash(), t.rewardRep(),
                t.difficulty() == null ? Difficulty.EASY : t.difficulty(), System.currentTimeMillis()));
        mgr.setDirty();
        player.playNotifySound(SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.8f, 1.3f);
        player.sendSystemMessage(Component.literal("§6[Контракт «" + faction.displayName() + "»] §f" + t.title()
                + " §7→ Награда: §a+$" + Skills.contractCash(player, t.type(), t.rewardCash()) + " §7и §b+" + t.rewardRep() + " реп§7."));
        player.sendSystemMessage(Component.literal("§7Сдать/проверить: §f/zwquest claim §7или кнопка «Контракт» у лидера."));
        return 1;
    }

    private static boolean atDailyLimit(ServerPlayer player, History history) {
        int limit = maxPerDayPerFaction + (Skills.extraContractAvailable(player) ? 1 : 0);
        return history.completedToday() >= limit;
    }

    public SyncContractsPacket snapshot(ServerPlayer player, boolean open, Faction faction) {
        Active cur = active.get(player.getUUID());
        List<SyncContractsPacket.FactionInfo> tabs = new ArrayList<>();
        for (Faction f : CONTRACT_FACTIONS) {
            History h = history(player.getUUID(), f);
            var offers = TEMPLATES.getOrDefault(f, List.of()).stream()
                    .map(row -> new SyncContractsPacket.Row(row.id(), title(row.title()), row.goal(),
                            Skills.contractCash(player, row.type(), row.rewardCash()),
                            row.rewardRep(), row.difficulty() == null ? Difficulty.EASY : row.difficulty())).toList();
            tabs.add(new SyncContractsPacket.FactionInfo(f.id(), f.displayName(), h.cooldownSeconds(), h.completedToday(),
                    Math.max(h.completedToday(), maxPerDayPerFaction + (Skills.extraContractAvailable(player) ? 1 : 0)),
                    h.completedTotal(), offers));
        }
        var current = cur == null ? null : new SyncContractsPacket.Active(cur.factionId(), title(cur.title()),
                Math.min(cur.goal(), cur.type().equals("DELIVER") ? countItem(player, cur.target()) : cur.progress()),
                cur.goal(), cur.difficulty(), Skills.contractCash(player, cur.type(), cur.rewardCash()), cur.rewardRep());
        String selected = faction != null && CONTRACT_FACTIONS.contains(faction) ? faction.id()
                : current != null ? current.faction() : Faction.OPLOT.id();
        return new SyncContractsPacket(open, selected, tabs, current);
    }

    private static String title(String title) {
        return title.length() <= 96 ? title : title.substring(0, 96);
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
                + "§7→ §a$" + Skills.contractCash(player, cur.type(), cur.rewardCash()) + " §b+" + cur.rewardRep() + " реп"));
        return 1;
    }

    private static int cancel(ServerPlayer player) {
        ContractManager mgr = get(player.server);
        Active cancelled = mgr.active.remove(player.getUUID());
        if (cancelled == null) {
            player.sendSystemMessage(Component.literal("§7[Контракт] Отменять нечего."));
            return 0;
        }
        mgr.setDirty();
        Faction faction = Faction.byId(cancelled.factionId());
        if (faction != null && System.currentTimeMillis() - cancelled.acceptedAt() > 60_000) {
            FactionData.get(player.server).addScore(player.getStringUUID(), faction, -2);
            player.sendSystemMessage(Component.literal("§e[Контракт] Задание отменено. −2 репутации у фракции «"
                    + faction.displayName() + "»."));
        } else {
            player.sendSystemMessage(Component.literal("§e[Контракт] Задание отменено без штрафа."));
        }
        return 1;
    }

    private static int claim(ServerPlayer player) {
        if (!canUse(player)) {
            return 0;
        }
        ContractManager mgr = get(player.server);
        Active cur = mgr.active.get(player.getUUID());
        if (cur == null) {
            player.sendSystemMessage(Component.literal("§7[Контракт] У вас нет активного задания."));
            return 0;
        }
        Faction faction = Faction.byId(cur.factionId());
        History old = mgr.history(player.getUUID(), faction);
        if (atDailyLimit(player, old) || old.cooldownSeconds() > 0) {
            player.sendSystemMessage(Component.literal("§e[Контракт] Перезарядка или дневной лимит фракции."));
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
        if (old.completedToday() >= maxPerDayPerFaction) {
            Skills.useExtraContract(player);
        }
        int payout = Skills.contractCash(player, cur.type(), cur.rewardCash());
        mgr.active.remove(player.getUUID());
        if (faction != null) {
            mgr.history.computeIfAbsent(player.getUUID(), key -> new EnumMap<>(Faction.class)).put(faction,
                    new History(LocalDate.now().toEpochDay(), old.completedToday() + 1,
                            (int) Math.min((long) old.completedTotal() + 1L, Integer.MAX_VALUE),
                            System.currentTimeMillis() + 60_000L * cooldownMinutes));
        }
        mgr.setDirty();
        WalletItem.creditPlayer(player, payout);
        Skills.award(player, SkillBranch.ENGINEER, 50);
        int newRep = faction == null ? 0 : FactionData.get(player.server).addScore(player.getStringUUID(), faction, cur.rewardRep());
        player.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.9f, 1.15f);
        player.sendSystemMessage(Component.literal("§a[Контракт выполнен] §f«" + cur.title() + "» → §a+$"
                + payout + " §7и §b+" + cur.rewardRep() + " реп «"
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
                cur.target(), cur.goal(), next, cur.rewardCash(), cur.rewardRep(), cur.difficulty(), cur.acceptedAt()));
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
                || victim.getPersistentData().getInt("zw_zone_elite") > 0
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
        Item item = item(itemId);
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
        Item item = item(itemId);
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

    private static Item item(String itemId) {
        ResourceLocation id = itemId == null ? null : ResourceLocation.tryParse(itemId);
        return id == null ? Items.AIR : BuiltInRegistries.ITEM.get(id);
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
            t.putString("difficulty", a.difficulty().name());
            t.putLong("acceptedAt", a.acceptedAt());
            tag.put(e.getKey().toString(), t);
        }
        root.put("active", tag);
        var historyTag = new CompoundTag();
        history.forEach((id, entries) -> {
            var player = new CompoundTag();
            entries.forEach((faction, h) -> {
                var row = new CompoundTag();
                row.putLong("day", h.day());
                row.putInt("daily", h.daily());
                row.putInt("completedTotal", h.completedTotal());
                row.putLong("cooldownUntil", h.cooldownUntil());
                player.put(faction.id(), row);
            });
            historyTag.put(id.toString(), player);
        });
        root.put("history", historyTag);
        return root;
    }

    private static ContractManager load(CompoundTag root) {
        ContractManager m = new ContractManager();
        CompoundTag tag = root.getCompound("active");
        for (String k : tag.getAllKeys()) {
            try {
                CompoundTag t = tag.getCompound(k);
                if (!t.contains("acceptedAt")) {
                    m.setDirty();
                }
                m.active.put(UUID.fromString(k), new Active(
                        t.getString("id"), t.getString("faction"), t.getString("type"), t.getString("title"),
                        t.getString("target"), t.getInt("goal"), t.getInt("progress"), t.getInt("cash"), t.getInt("rep"),
                        Difficulty.parse(t.getString("difficulty")),
                        t.contains("acceptedAt") ? t.getLong("acceptedAt") : System.currentTimeMillis()));
            } catch (IllegalArgumentException ignored) {}
        }
        var historyTag = root.getCompound("history");
        for (String id : historyTag.getAllKeys()) {
            try {
                var player = historyTag.getCompound(id);
                var entries = new EnumMap<Faction, History>(Faction.class);
                for (Faction f : CONTRACT_FACTIONS) {
                    if (player.contains(f.id())) {
                        var row = player.getCompound(f.id());
                        entries.put(f, new History(row.getLong("day"), Math.max(0, row.getInt("daily")),
                                Math.max(0, row.getInt("completedTotal")), row.getLong("cooldownUntil")));
                    }
                }
                m.history.put(UUID.fromString(id), entries);
            } catch (IllegalArgumentException ignored) {}
        }
        return m;
    }
}
