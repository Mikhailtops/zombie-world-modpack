package dev.zombieworld.admin;

import com.mojang.logging.LogUtils;
import dev.zombieworld.economy.MarketEconomy;
import dev.zombieworld.events.EventClass;
import dev.zombieworld.events.EventData;
import dev.zombieworld.events.EventManager;
import dev.zombieworld.events.EventType;
import dev.zombieworld.groups.Groups;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.net.AdminActionPacket;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncAdminPacket;
import dev.zombieworld.net.SyncAdminPacket.AlertRow;
import dev.zombieworld.net.SyncAdminPacket.PlayerRow;
import dev.zombieworld.pda.PdaManager;
import dev.zombieworld.skills.Skills;
import dev.zombieworld.zones.ZoneManager;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

/**
 * Server-side admin control panel backend and real-time anti-abuse / anti-dupe watchdog.
 * All actions strictly verify OP level >= 2 on the server.
 */
public final class AdminGuard {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_ALERTS = 40;
    private static final long ALERT_COOLDOWN_MS = 30_000L;
    private static final long MONEY_SPIKE_THRESHOLD = 1500L;
    private static final double SPEED_THRESHOLD_BPS = 65.0;

    private static final Set<String> ILLEGAL_ITEMS = Set.of(
            "minecraft:command_block",
            "minecraft:repeating_command_block",
            "minecraft:chain_command_block",
            "minecraft:barrier",
            "minecraft:bedrock",
            "minecraft:structure_block",
            "minecraft:jigsaw",
            "minecraft:debug_stick"
    );
    private static final Set<String> RARE_ITEMS = Set.of(
            "zombieworld:keycard_red",
            "zombieworld:airstrike_beacon",
            "zombieworld:spec_reset_token",
            "zombieworld:ruble_500"
    );

    private record FreezeSpot(ResourceKey<Level> dim, double x, double y, double z) {}

    private static final class Track {
        long lastBalance;
        long windowStartMs;
        long windowBalanceStart;
        double lastX, lastZ;
        String lastDim = "";
        long legitMoveUntilMs;
        int rareGainCount;
        long rareWindowStartMs;
        int safeBreakCount;
        long safeBreakStartMs;
        int pickupSpamCount;
        long pickupSpamStartMs;
        int totalAlerts;
    }

    private static final Map<UUID, Track> TRACKS = new HashMap<>();
    private static final Map<UUID, FreezeSpot> FROZEN = new HashMap<>();
    private static final Map<String, Long> COOLDOWNS = new HashMap<>();
    private static final Deque<AlertRow> ALERTS = new ArrayDeque<>();
    private static final Set<UUID> MUTED_ADMINS = new HashSet<>();
    private static final Map<UUID, UUID> LAST_INSPECTED = new HashMap<>();

    private AdminGuard() {}

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zwadmin")
                .requires(source -> source.hasPermission(2))
                .executes(ctx -> {
                    ServerPlayer admin = ctx.getSource().getPlayerOrException();
                    sendSnapshot(admin, true, LAST_INSPECTED.get(admin.getUUID()));
                    return 1;
                }));
    }

    /** Temporarily exempts a player from speed/teleport false positives (e.g. heli evac, admin TP). */
    public static void markLegitMove(ServerPlayer player, int seconds) {
        Track t = TRACKS.computeIfAbsent(player.getUUID(), ignored -> new Track());
        t.legitMoveUntilMs = Math.max(t.legitMoveUntilMs, System.currentTimeMillis() + seconds * 1000L);
        t.lastX = player.getX();
        t.lastZ = player.getZ();
        t.lastDim = player.serverLevel().dimension().location().toString();
    }

    public static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();

        // Keep frozen players locked smoothly in place (every 5 ticks)
        if (!FROZEN.isEmpty() && server.getTickCount() % 5 == 0) {
            for (var entry : new ArrayList<>(FROZEN.entrySet())) {
                ServerPlayer p = server.getPlayerList().getPlayer(entry.getKey());
                if (p == null) continue;
                FreezeSpot spot = entry.getValue();
                ServerLevel lvl = server.getLevel(spot.dim);
                if (lvl != null && (p.serverLevel() != lvl || p.distanceToSqr(spot.x, spot.y, spot.z) > 0.25)) {
                    markLegitMove(p, 2);
                    p.teleportTo(lvl, spot.x, spot.y, spot.z, p.getYRot(), p.getXRot());
                    p.setDeltaMovement(0, 0, 0);
                }
                if (server.getTickCount() % 20 == 0) {
                    p.displayClientMessage(Component.literal("§c§lВы заморожены администратором для проверки."), true);
                }
            }
        }

        if (server.getTickCount() % 20 != 0) return;

        long now = System.currentTimeMillis();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Track t = TRACKS.computeIfAbsent(player.getUUID(), ignored -> initTrack(player, now));
            boolean creativeOrOp = player.isCreative() || player.isSpectator() || player.hasPermissions(2);
            String dim = player.serverLevel().dimension().location().toString();

            if (!creativeOrOp) {
                checkInventoryAnomalies(server, player);
            }

            long balance = WalletItem.totalPlayerBalance(player);
            if (now - t.windowStartMs > 30_000L) {
                t.windowStartMs = now;
                t.windowBalanceStart = t.lastBalance;
            }
            long delta = balance - t.windowBalanceStart;
            if (!creativeOrOp && delta >= MONEY_SPIKE_THRESHOLD) {
                flag(server, player, "money_spike", true,
                        "Скачок баланса: +$" + delta + " за <30 с (сейчас $" + balance + ")");
                t.windowBalanceStart = balance;
                t.windowStartMs = now;
            }
            t.lastBalance = balance;

            if (!t.lastDim.isEmpty() && t.lastDim.equals(dim)) {
                double dx = player.getX() - t.lastX;
                double dz = player.getZ() - t.lastZ;
                double dist = Math.hypot(dx, dz);
                if (!creativeOrOp && !FROZEN.containsKey(player.getUUID())
                        && now > t.legitMoveUntilMs && dist > SPEED_THRESHOLD_BPS
                        && !player.isFallFlying() && !player.isPassenger()) {
                    flag(server, player, "speed_jump", false,
                            String.format("Резкий скачок координат: %.0f бл/с (%s %d,%d,%d)",
                                    dist, shortDim(dim), player.getBlockX(), player.getBlockY(), player.getBlockZ()));
                }
            }
            t.lastX = player.getX();
            t.lastZ = player.getZ();
            t.lastDim = dim;
        }
    }

    public static void onPickup(EntityItemPickupEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (FROZEN.containsKey(player.getUUID())) {
            event.setCanceled(true);
            return;
        }
        if (player.isCreative() || player.hasPermissions(2)) return;
        ItemStack stack = event.getItem().getItem();
        if (stack.isEmpty()) return;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String key = id.toString();
        long now = System.currentTimeMillis();
        Track t = TRACKS.computeIfAbsent(player.getUUID(), ignored -> initTrack(player, now));

        if (RARE_ITEMS.contains(key)) {
            if (now - t.rareWindowStartMs > 15_000L) {
                t.rareWindowStartMs = now;
                t.rareGainCount = 0;
            }
            t.rareGainCount += stack.getCount();
            if (t.rareGainCount >= 2) {
                flag(player.server, player, "rare_gain", false,
                        "Быстрый подбор редких предметов: " + id.getPath() + " (×" + t.rareGainCount + " за 15 с)");
            }
        }
        if (WalletItem.valueOf(stack) > 0 || key.startsWith("zombieworld:keycard_")) {
            if (now - t.pickupSpamStartMs > 10_000L) {
                t.pickupSpamStartMs = now;
                t.pickupSpamCount = 0;
            }
            t.pickupSpamCount += stack.getCount();
            if (t.pickupSpamCount >= 18) {
                flag(player.server, player, "pickup_spam", false,
                        "Подозрительный спам подбора валюты/карт: ×" + t.pickupSpamCount + " за 10 с");
            }
        }
    }

    public static void onBreakAttempt(BlockEvent.BreakEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player) || !(event.getLevel() instanceof ServerLevel level)) return;
        if (FROZEN.containsKey(player.getUUID())) {
            event.setCanceled(true);
            return;
        }
        if (player.isCreative() || player.hasPermissions(2)) return;
        if (!ZoneManager.isSafe(level, event.getPos())) return;
        long now = System.currentTimeMillis();
        Track t = TRACKS.computeIfAbsent(player.getUUID(), ignored -> initTrack(player, now));
        if (now - t.safeBreakStartMs > 15_000L) {
            t.safeBreakStartMs = now;
            t.safeBreakCount = 0;
        }
        t.safeBreakCount++;
        if (t.safeBreakCount >= 6) {
            flag(player.server, player, "safe_break", false,
                    "Частые попытки ломать блоки в SAFE (" + event.getPos().toShortString() + ")");
            t.safeBreakCount = 0;
        }
    }

    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        TRACKS.remove(id);
        FROZEN.remove(id);
        LAST_INSPECTED.remove(id);
        MUTED_ADMINS.remove(id);
    }

    public static void stopping(ServerStoppingEvent event) {
        TRACKS.clear();
        FROZEN.clear();
        COOLDOWNS.clear();
        LAST_INSPECTED.clear();
        MUTED_ADMINS.clear();
    }

    private static Track initTrack(ServerPlayer p, long now) {
        Track t = new Track();
        long bal = WalletItem.totalPlayerBalance(p);
        t.lastBalance = bal;
        t.windowBalanceStart = bal;
        t.windowStartMs = now;
        t.lastX = p.getX();
        t.lastZ = p.getZ();
        t.lastDim = p.serverLevel().dimension().location().toString();
        return t;
    }

    private static void checkInventoryAnomalies(MinecraftServer server, ServerPlayer player) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.getCount() > stack.getMaxStackSize()) {
                flag(server, player, "overstack", true,
                        "Невозможный стак: " + BuiltInRegistries.ITEM.getKey(stack.getItem())
                                + " ×" + stack.getCount() + " (макс " + stack.getMaxStackSize() + ")");
                return;
            }
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (ILLEGAL_ITEMS.contains(id)) {
                flag(server, player, "illegal_item", true, "Запрещённый предмет у игрока: " + id);
                return;
            }
        }
    }

    private static void flag(MinecraftServer server, ServerPlayer player, String rule, boolean high, String reason) {
        long now = System.currentTimeMillis();
        String cdKey = player.getUUID() + ":" + rule;
        Long until = COOLDOWNS.get(cdKey);
        if (until != null && until > now) {
            return;
        }
        COOLDOWNS.put(cdKey, now + ALERT_COOLDOWN_MS);
        Track t = TRACKS.get(player.getUUID());
        if (t != null) t.totalAlerts++;

        String stamp = LocalTime.now().format(CLOCK);
        String name = player.getGameProfile().getName();
        AlertRow row = new AlertRow(stamp, high, name, reason);
        synchronized (ALERTS) {
            ALERTS.addFirst(row);
            while (ALERTS.size() > MAX_ALERTS) ALERTS.removeLast();
        }
        LOGGER.warn("[ADMIN-GUARD][{}] {}: {}", high ? "HIGH" : "WARN", name, reason);

        Component chat = Component.literal((high ? "§c§l[АДМИН-ЩИТ] §c" : "§e[АДМИН-ЩИТ] §e")
                + name + " §7→ §f" + reason);
        for (ServerPlayer admin : server.getPlayerList().getPlayers()) {
            if (!admin.hasPermissions(2) || MUTED_ADMINS.contains(admin.getUUID())) continue;
            admin.sendSystemMessage(chat);
            if (high) {
                admin.playNotifySound(SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.MASTER, 0.9F, 0.65F);
            }
        }
    }

    public static void handleAction(ServerPlayer admin, AdminActionPacket pkt) {
        if (!admin.hasPermissions(2)) {
            admin.sendSystemMessage(Component.literal("§cНет прав доступа."));
            return;
        }
        MinecraftServer server = admin.server;
        ServerPlayer target = pkt.target() == null ? null : server.getPlayerList().getPlayer(pkt.target());
        UUID inspected = LAST_INSPECTED.get(admin.getUUID());

        switch (pkt.action()) {
            case OPEN -> sendSnapshot(admin, true, inspected);
            case REFRESH -> sendSnapshot(admin, false, inspected);
            case INSPECT_INV -> {
                if (target != null) {
                    inspected = target.getUUID();
                    LAST_INSPECTED.put(admin.getUUID(), inspected);
                }
                sendSnapshot(admin, false, inspected);
            }
            case TP_TO -> {
                if (target != null) {
                    markLegitMove(admin, 6);
                    admin.teleportTo(target.serverLevel(), target.getX(), target.getY(), target.getZ(),
                            admin.getYRot(), admin.getXRot());
                    admin.sendSystemMessage(Component.literal("§a[Админ] §fТелепорт к " + target.getGameProfile().getName()));
                }
            }
            case TP_HERE -> {
                if (target != null) {
                    markLegitMove(target, 6);
                    target.teleportTo(admin.serverLevel(), admin.getX(), admin.getY(), admin.getZ(),
                            target.getYRot(), target.getXRot());
                    if (FROZEN.containsKey(target.getUUID())) {
                        FROZEN.put(target.getUUID(), new FreezeSpot(admin.serverLevel().dimension(), admin.getX(), admin.getY(), admin.getZ()));
                    }
                    admin.sendSystemMessage(Component.literal("§a[Админ] §fПризван " + target.getGameProfile().getName()));
                }
            }
            case TOGGLE_SPEC -> {
                GameType next = admin.gameMode.getGameModeForPlayer() == GameType.SPECTATOR
                        ? GameType.CREATIVE : GameType.SPECTATOR;
                admin.setGameMode(next);
                if (target != null && next == GameType.SPECTATOR) {
                    markLegitMove(admin, 6);
                    admin.teleportTo(target.serverLevel(), target.getX(), target.getY() + 2, target.getZ(),
                            admin.getYRot(), admin.getXRot());
                }
            }
            case HEAL -> {
                if (target != null) {
                    target.setHealth(target.getMaxHealth());
                    target.getFoodData().eat(20, 20.0F);
                    target.removeAllEffects();
                    admin.sendSystemMessage(Component.literal("§a[Админ] §fВылечен " + target.getGameProfile().getName()));
                }
            }
            case TOGGLE_FREEZE -> {
                if (target != null && target != admin) {
                    if (FROZEN.remove(target.getUUID()) != null) {
                        target.sendSystemMessage(Component.literal("§aПроверка завершена. Вы разморожены."));
                        admin.sendSystemMessage(Component.literal("§a[Админ] §fРазморожен " + target.getGameProfile().getName()));
                    } else {
                        FROZEN.put(target.getUUID(), new FreezeSpot(target.serverLevel().dimension(),
                                target.getX(), target.getY(), target.getZ()));
                        target.sendSystemMessage(Component.literal("§cВы заморожены администратором для проверки."));
                        admin.sendSystemMessage(Component.literal("§e[Админ] §fЗаморожен " + target.getGameProfile().getName()));
                    }
                }
            }
            case CONFISCATE_ILLEGAL -> {
                if (target != null) {
                    int removed = confiscateAnomalies(target);
                    admin.sendSystemMessage(Component.literal(removed > 0
                            ? "§e[Админ] §fИзъято/исправлено слотов у " + target.getGameProfile().getName() + ": " + removed
                            : "§a[Админ] §fУ " + target.getGameProfile().getName() + " запрещённых/перестаканных предметов нет."));
                }
            }
            case KICK -> {
                if (target != null && target != admin) {
                    target.connection.disconnect(Component.literal("Кикнут администратором."));
                    admin.sendSystemMessage(Component.literal("§e[Админ] §fИгрок кикнут."));
                }
            }
            case CLEAR_ALERTS -> {
                synchronized (ALERTS) { ALERTS.clear(); }
                TRACKS.values().forEach(tr -> tr.totalAlerts = 0);
            }
            case TOGGLE_MUTE -> {
                if (!MUTED_ADMINS.add(admin.getUUID())) MUTED_ADMINS.remove(admin.getUUID());
            }
            case TIME_DAY -> server.overworld().setDayTime(1000L);
            case TIME_NIGHT -> server.overworld().setDayTime(13000L);
            case WEATHER_CLEAR -> {
                server.overworld().setWeatherParameters(12000, 0, false, false);
                admin.sendSystemMessage(Component.literal("§a[Админ] §fПогода: ясно."));
            }
            case AIRDROP_C1 -> startAdminEvent(admin, EventType.AIRDROP, EventClass.C1);
            case AIRDROP_C2 -> startAdminEvent(admin, EventType.AIRDROP, EventClass.C2);
            case AIRDROP_C3 -> startAdminEvent(admin, EventType.AIRDROP, EventClass.C3);
            case HORDE -> startAdminEvent(admin, EventType.HORDE, EventClass.C2);
            case STOP_EVENTS -> {
                EventData ed = EventData.get(server);
                var stopped = new ArrayList<>(ed.active());
                for (var ev : stopped) ed.remove(ev);
                if (EventManager.instance() != null) EventManager.instance().onEventsStopped(server, stopped);
                admin.sendSystemMessage(Component.literal("§e[Админ] §fОстановлено ивентов: " + stopped.size()));
            }
            case RELOAD_CONFIGS -> {
                MarketEconomy.reload(server);
                int pdaCount = PdaManager.instance() != null ? PdaManager.instance().reloadMarket() : 0;
                if (ZoneManager.instance() != null) ZoneManager.instance().reloadConfig(server);
                if (EventManager.instance() != null) EventManager.instance().reloadConfig();
                admin.sendSystemMessage(Component.literal("§a[Админ] §fОбновлены экономика, КПК (" + pdaCount + "), зоны и ивенты."));
            }
            case SAVE_WORLD -> {
                server.saveEverything(false, true, true);
                admin.sendSystemMessage(Component.literal("§a[Админ] §fМир сохранён."));
            }
            case CLEAR_MOBS -> {
                ServerLevel lvl = admin.serverLevel();
                AABB box = new AABB(admin.blockPosition()).inflate(80, 32, 80);
                int removed = 0;
                for (Monster m : lvl.getEntitiesOfClass(Monster.class, box,
                        mob -> !mob.hasCustomName() && !mob.getPersistentData().hasUUID("zw_wave_group"))) {
                    if (m.getPersistentData().contains("zw_guard_id")) continue;
                    m.discard();
                    removed++;
                }
                admin.sendSystemMessage(Component.literal("§e[Админ] §fУбрано обычных мобов рядом (80 бл.): " + removed));
            }
            case AUDIT_SNAPSHOT -> {
                LOGGER.info("[ADMIN-SNAPSHOT] Requested by {}:", admin.getGameProfile().getName());
                for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                    long total = WalletItem.totalPlayerBalance(p);
                    long wallet = walletBalanceOnly(p);
                    LOGGER.info("[ADMIN-SNAPSHOT] {} | total=${} (wallet=${}, loose=${}) | {} {},{},{} | mode={}",
                            p.getGameProfile().getName(), total, wallet, total - wallet,
                            shortDim(p.serverLevel().dimension().location().toString()),
                            p.getBlockX(), p.getBlockY(), p.getBlockZ(),
                            p.gameMode.getGameModeForPlayer().getName());
                }
                admin.sendSystemMessage(Component.literal("§a[Админ] §fСнимок балансов и координат записан в latest.log."));
            }
            case RAID_C1 -> triggerGroupRaid(admin, pkt.text(), 1);
            case RAID_C2 -> triggerGroupRaid(admin, pkt.text(), 2);
            case RAID_C3 -> triggerGroupRaid(admin, pkt.text(), 3);
            case ZOMBIE_WAVE -> triggerGroupWave(admin, pkt.text());
        }
        sendSnapshot(admin, false, inspected);
    }

    private static int confiscateAnomalies(ServerPlayer target) {
        int fixed = 0;
        Inventory inv = target.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            if (ILLEGAL_ITEMS.contains(id)) {
                LOGGER.warn("[ADMIN-CONFISCATE] Removed illegal {} x{} from {}", id, s.getCount(), target.getGameProfile().getName());
                inv.setItem(i, ItemStack.EMPTY);
                fixed++;
            } else if (s.getCount() > s.getMaxStackSize()) {
                LOGGER.warn("[ADMIN-CONFISCATE] Trimmed overstack {} x{} -> {} for {}",
                        id, s.getCount(), s.getMaxStackSize(), target.getGameProfile().getName());
                s.setCount(s.getMaxStackSize());
                fixed++;
            }
        }
        if (fixed > 0) inv.setChanged();
        return fixed;
    }

    private static void startAdminEvent(ServerPlayer admin, EventType type, EventClass cls) {
        EventManager evm = EventManager.instance();
        if (evm == null) return;
        var started = evm.startEvent(admin.server, type, admin, true, false, cls);
        admin.sendSystemMessage(Component.literal(started != null
                ? "§a[Админ] §fЗапущен ивент: " + type.id() + " (" + cls.name() + ")"
                : "§c[Админ] §fНе удалось запустить ивент здесь."));
    }

    private static void triggerGroupRaid(ServerPlayer admin, String name, int tier) {
        boolean ok = Groups.adminStartRaid(admin.server, name, tier);
        admin.sendSystemMessage(Component.literal(ok
                ? "§a[Админ] §fНалёт «Железных Псов» C" + tier + " запущен на «" + name + "»."
                : "§c[Админ] §fНе удалось запустить налёт на «" + name + "»."));
    }

    private static void triggerGroupWave(ServerPlayer admin, String name) {
        boolean ok = Groups.adminStartWave(admin.server, name, 0);
        admin.sendSystemMessage(Component.literal(ok
                ? "§a[Админ] §fВолна зомби запущена на «" + name + "»."
                : "§c[Админ] §fНе удалось запустить волну на «" + name + "»."));
    }

    private static void sendSnapshot(ServerPlayer admin, boolean open, UUID inspectedId) {
        MinecraftServer server = admin.server;
        double mspt = server.getAverageTickTime();
        double tps = mspt <= 0.001 ? 20.0 : Math.min(20.0, 1000.0 / mspt);
        Runtime rt = Runtime.getRuntime();
        int usedMb = (int) ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L));
        int maxMb = (int) (rt.maxMemory() / (1024L * 1024L));
        int events = EventData.get(server).active().size();
        List<String> groupNames = Groups.groupNames(server);
        int entitiesNear = admin.serverLevel().getEntities(admin, new AABB(admin.blockPosition()).inflate(96)).size();

        long totalOnlineCash = 0L;
        List<PlayerRow> rows = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            long total = WalletItem.totalPlayerBalance(p);
            long wallet = walletBalanceOnly(p);
            long loose = Math.max(0L, total - wallet);
            totalOnlineCash += total;
            Track t = TRACKS.get(p.getUUID());
            String gName = Groups.groupNameOf(server, p.getUUID());
            var snap = Skills.snapshot(p, false);
            String skill = switch (snap.branch()) {
                case ASSAULT -> "Штурмовик " + snap.level();
                case SCOUT -> "Разведчик " + snap.level();
                case MEDIC -> "Медик " + snap.level();
                case ENGINEER -> "Инженер " + snap.level();
                default -> "Без ветки";
            };
            rows.add(new PlayerRow(
                    p.getUUID(), p.getGameProfile().getName(), p.latency,
                    Math.round(p.getHealth()), Math.round(p.getMaxHealth()),
                    p.gameMode.getGameModeForPlayer().getName(),
                    shortDim(p.serverLevel().dimension().location().toString()),
                    p.getBlockX(), p.getBlockY(), p.getBlockZ(),
                    total, wallet, loose,
                    gName, skill, t == null ? 0 : t.totalAlerts, FROZEN.containsKey(p.getUUID())));
        }

        List<AlertRow> alertList;
        synchronized (ALERTS) {
            alertList = new ArrayList<>(ALERTS);
        }

        String inspectedName = "";
        List<ItemStack> items = List.of();
        ServerPlayer target = inspectedId == null ? null : server.getPlayerList().getPlayer(inspectedId);
        if (target != null) {
            inspectedName = target.getGameProfile().getName();
            items = new ArrayList<>(41);
            Inventory inv = target.getInventory();
            for (int i = 0; i < 36; i++) items.add(inv.getItem(i).copy());
            for (int i = 0; i < 4; i++) items.add(inv.armor.get(i).copy());
            items.add(inv.offhand.get(0).copy());
        } else {
            inspectedId = null;
        }

        ModNetwork.sendAdmin(admin, new SyncAdminPacket(
                open, MUTED_ADMINS.contains(admin.getUUID()),
                tps, mspt, usedMb, maxMb, events, groupNames.size(),
                totalOnlineCash, entitiesNear,
                rows, alertList, groupNames, inspectedId, inspectedName, items));
    }

    private static long walletBalanceOnly(ServerPlayer p) {
        long sum = 0L;
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.getItem() instanceof WalletItem) sum += WalletItem.totalBalance(s);
        }
        return sum;
    }

    private static String shortDim(String full) {
        return switch (full) {
            case "zombieworld:city" -> "Город";
            case "minecraft:overworld" -> "Пустошь";
            case "minecraft:the_nether" -> "Ад";
            case "minecraft:the_end" -> "Энд";
            default -> full;
        };
    }
}
