package dev.zombieworld.events;

import com.mojang.logging.LogUtils;
import dev.zombieworld.blocks.AirdropCrateBlock;
import dev.zombieworld.blocks.AirdropCrateBlockEntity;
import dev.zombieworld.blocks.ModBlocks;
import dev.zombieworld.loot.ClaimProtection;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncEventZonesPacket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

public final class EventManager {
    public static final ResourceLocation CITY_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "city");
    private static final ResourceKey<Level> CITY_KEY = ResourceKey.create(Registries.DIMENSION, CITY_ID);
    private static final ResourceLocation RARE_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_rare");
    private static final ResourceLocation MILITARY_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_military");
    private static final ResourceLocation MEDICAL_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_medical");
    private static final double BOSSBAR_RANGE_SQ = 280.0 * 280.0;

    private final Random random = new Random();
    private final Map<Integer, ServerBossEvent> bossBars = new HashMap<>();
    private EventConfig config = EventConfig.DEFAULT;
    private ClaimProtection claims;
    private int tickCounter = 0;

    public void registerCommands(RegisterCommandsEvent event) {
        EventCommands.register(event.getDispatcher(), this);
    }

    public void serverStarted(ServerStartedEvent event) {
        config = EventConfig.load();
        claims = new ClaimProtection();
        scheduleNextIfUnset(event.getServer());
        syncZones(event.getServer());
    }

    public void serverStopping(ServerStoppingEvent event) {
        for (ServerBossEvent bar : bossBars.values()) {
            bar.removeAllPlayers();
        }
        bossBars.clear();
        claims = null;
    }

    public void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ModNetwork.sendZonesToPlayer(player, buildZones(player.server));
        }
    }

    public void reloadConfig() {
        config = EventConfig.load();
    }

    public EventConfig config() {
        return config;
    }

    public void onEventsStopped(MinecraftServer server) {
        EventData data = EventData.get(server);
        var aliveIds = data.active().stream().map(e -> e.id).toList();
        bossBars.entrySet().removeIf(entry -> {
            if (!aliveIds.contains(entry.getKey())) {
                entry.getValue().removeAllPlayers();
                return true;
            }
            return false;
        });
        syncZones(server);
    }

    private void scheduleNextIfUnset(MinecraftServer server) {
        EventData data = EventData.get(server);
        if (data.nextAutoGameTime() <= 0) {
            data.setNextAutoGameTime(server.overworld().getGameTime() + randomCooldownTicks());
        }
    }

    private long randomCooldownTicks() {
        int span = Math.max(0, config.cooldownMaxMinutes() - config.cooldownMinMinutes());
        int minutes = config.cooldownMinMinutes() + (span > 0 ? random.nextInt(span + 1) : 0);
        return minutes * 1200L;
    }

    public void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (++tickCounter < 20) {
            return;
        }
        tickCounter = 0;

        MinecraftServer server = event.getServer();
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null) {
            return;
        }
        long now = city.getGameTime();
        EventData data = EventData.get(server);
        boolean zonesChanged = false;

        List<EventData.ActiveEvent> toRemove = new ArrayList<>();
        for (EventData.ActiveEvent ev : List.copyOf(data.active())) {
            if (ev.phase == EventData.Phase.WARNING) {
                if (now >= ev.triggerGameTime) {
                    activateEvent(city, ev, now);
                    data.markDirty();
                    zonesChanged = true;
                }
            } else {
                if (ev.type != EventType.WAVE && city.hasChunkAt(ev.pos)) {
                    boolean isAirdrop = ev.type == EventType.AIRDROP;
                    var particle = isAirdrop
                            ? ParticleTypes.CAMPFIRE_SIGNAL_SMOKE : ParticleTypes.CAMPFIRE_COSY_SMOKE;
                    city.sendParticles(particle,
                            ev.pos.getX() + 0.5, ev.pos.getY() + 1.25, ev.pos.getZ() + 0.5,
                            isAirdrop ? 5 : 3, 0.2, 1.0, 0.2, 0.02);
                    if (isAirdrop) {
                        if (!ev.unlockAnnounced && now >= ev.unlockGameTime) {
                            ev.unlockAnnounced = true;
                            unlockAirdropCrate(city, ev);
                            data.markDirty();
                            zonesChanged = true;
                            broadcastWithWaypoint(server,
                                    "§6[104.2 FM] §aАирдроп #" + ev.id + " разблокирован! Координаты: §f"
                                            + ev.pos.getX() + " " + ev.pos.getY() + " " + ev.pos.getZ(),
                                    "Аирдроп #" + ev.id, ev.pos);
                            city.playSound(null, ev.pos, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.5f, 0.9f);
                        } else if (!ev.unlockAnnounced) {
                            city.sendParticles(ParticleTypes.FLAME,
                                    ev.pos.getX() + 0.5, ev.pos.getY() + 1.15, ev.pos.getZ() + 0.5,
                                    2, 0.15, 0.1, 0.15, 0.01);
                        }
                        updateAirdropBossBar(city, ev, now);
                    }
                }
                if (now >= ev.expireGameTime) {
                    toRemove.add(ev);
                    removeBossBar(ev.id);
                    if (ev.type != EventType.WAVE) {
                        broadcast(server, Component.literal(
                                "§7[104.2 FM] Сигнал события «" + ev.type.displayName() + " #" + ev.id + "» угас."));
                    }
                    zonesChanged = true;
                }
            }
        }
        for (EventData.ActiveEvent rem : toRemove) {
            data.remove(rem);
        }
        if (zonesChanged) {
            syncZones(server);
        }

        if (config.enabled() && data.isAutoEnabled() && data.active().isEmpty()) {
            if (data.nextAutoGameTime() <= 0) {
                data.setNextAutoGameTime(now + randomCooldownTicks());
            } else if (now >= data.nextAutoGameTime()) {
                List<ServerPlayer> cityPlayers = city.players();
                if (server.getPlayerCount() >= config.minOnlinePlayers() && !cityPlayers.isEmpty()) {
                    ServerPlayer anchor = cityPlayers.get(random.nextInt(cityPlayers.size()));
                    EventType[] pool = EventType.values();
                    EventType chosen = pool[random.nextInt(pool.length)];
                    startEvent(server, chosen, anchor, false, false);
                }
                data.setNextAutoGameTime(now + randomCooldownTicks());
            }
        }
    }

    private void unlockAirdropCrate(ServerLevel city, EventData.ActiveEvent ev) {
        BlockState state = city.getBlockState(ev.pos);
        if (state.is(ModBlocks.AIRDROP_CRATE.get())) {
            city.setBlock(ev.pos, state.setValue(AirdropCrateBlock.LOCKED, false), 3);
        }
    }

    private void updateAirdropBossBar(ServerLevel city, EventData.ActiveEvent ev, long now) {
        ServerBossEvent bar = bossBars.computeIfAbsent(ev.id, id ->
                new ServerBossEvent(Component.literal("Аирдроп #" + id),
                        BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.NOTCHED_10));
        long leftTicks = Math.max(0, ev.unlockGameTime - now);
        if (leftTicks > 0) {
            long total = Math.max(20L, config.airdropUnlockSeconds() * 20L);
            long leftSec = (leftTicks + 19) / 20;
            bar.setColor(BossEvent.BossBarColor.YELLOW);
            bar.setProgress(Math.min(1.0f, Math.max(0.0f, (float) leftTicks / (float) total)));
            bar.setName(Component.literal("Аирдроп #" + ev.id + " • Разблокировка: " + leftSec + "с"));
        } else {
            bar.setColor(BossEvent.BossBarColor.GREEN);
            bar.setProgress(1.0f);
            bar.setName(Component.literal("Аирдроп #" + ev.id + " • ОТКРЫТ ["
                    + ev.pos.getX() + " " + ev.pos.getY() + " " + ev.pos.getZ() + "]"));
        }

        for (ServerPlayer player : city.getServer().getPlayerList().getPlayers()) {
            boolean inRange = player.serverLevel() == city
                    && player.blockPosition().distSqr(ev.pos) <= BOSSBAR_RANGE_SQ;
            if (inRange) {
                bar.addPlayer(player);
            } else {
                bar.removePlayer(player);
            }
        }
    }

    private void removeBossBar(int id) {
        ServerBossEvent bar = bossBars.remove(id);
        if (bar != null) {
            bar.removeAllPlayers();
        }
    }

    public void interactBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!level.dimension().location().equals(CITY_ID)) {
            return;
        }
        BlockPos pos = event.getPos();
        long now = level.getGameTime();
        EventData data = EventData.get(level.getServer());
        for (EventData.ActiveEvent ev : data.active()) {
            if (ev.type == EventType.AIRDROP && ev.phase == EventData.Phase.ACTIVE && ev.pos.equals(pos)) {
                long leftTicks = ev.unlockGameTime - now;
                if (leftTicks > 0) {
                    event.setCanceled(true);
                    long leftSec = (leftTicks + 19) / 20;
                    player.displayClientMessage(Component.literal(
                            "§c[Аирдроп] Контейнер заблокирован. Разблокировка через §e" + leftSec + " §cсек."), true);
                } else {
                    unlockAirdropCrate(level, ev);
                }
                return;
            }
        }
    }

    public EventData.ActiveEvent startEvent(MinecraftServer server, EventType type,
                                            ServerPlayer anchor, boolean immediate, boolean exactHere) {
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null) {
            return null;
        }
        BlockPos target = (exactHere && anchor != null && anchor.serverLevel() == city)
                ? anchor.blockPosition() : findSafeSpot(city, anchor);
        if (target == null) {
            return null;
        }
        long now = city.getGameTime();
        int warnTicks = immediate ? 0 : config.warningSeconds() * 20;
        long trigger = now + warnTicks;
        long unlock = trigger + (type == EventType.AIRDROP ? config.airdropUnlockSeconds() * 20L : 0L);
        long expire = trigger + config.cleanupMinutes() * 1200L;
        int approxX = target.getX() + random.nextInt(101) - 50;
        int approxZ = target.getZ() + random.nextInt(101) - 50;

        EventData data = EventData.get(server);
        EventData.ActiveEvent ev = new EventData.ActiveEvent(
                data.nextId(), type, target, approxX, approxZ,
                immediate ? EventData.Phase.ACTIVE : EventData.Phase.WARNING,
                trigger, unlock, expire);
        data.add(ev);

        if (immediate) {
            activateEvent(city, ev, now);
            data.markDirty();
        } else {
            String msg = switch (type) {
                case AIRDROP -> "§6[104.2 FM] §f...помехи... транспортный борт над городом! Сброс через §e"
                        + config.warningSeconds() + " сек§f около X≈" + approxX + ", Z≈" + approxZ + ".";
                case CONVOY -> "§6[104.2 FM] §f...стрельба и радиоперехват: разбитый конвой в районе X≈"
                        + approxX + ", Z≈" + approxZ + " (§e" + config.warningSeconds() + " сек§f).";
                case SOS -> "§6[104.2 FM] §f...SOS... раненые у схрона в секторе X≈"
                        + approxX + ", Z≈" + approxZ + " (§e" + config.warningSeconds() + " сек§f).";
                case WAVE -> "§6[104.2 FM] §f...внимание! Зафиксирован сильный шум в районе X≈"
                        + approxX + ", Z≈" + approxZ + " — орда движется!";
            };
            broadcastWithWaypoint(server, msg, type.displayName() + " #" + ev.id,
                    new BlockPos(approxX, target.getY(), approxZ));
        }
        syncZones(server);
        return ev;
    }

    private void activateEvent(ServerLevel city, EventData.ActiveEvent ev, long now) {
        ev.phase = EventData.Phase.ACTIVE;
        ev.unlockGameTime = now + (ev.type == EventType.AIRDROP ? config.airdropUnlockSeconds() * 20L : 0L);
        ev.expireGameTime = now + config.cleanupMinutes() * 1200L;
        if (!city.hasChunkAt(ev.pos)) {
            city.getChunk(ev.pos);
        }

        switch (ev.type) {
            case AIRDROP -> {
                placeAirdropCrate(city, ev.pos, RARE_LOOT, "§6Аирдроп #" + ev.id, config.airdropUnlockSeconds() > 0);
                spawnWave(city, ev.pos, 5, false);
                city.playSound(null, ev.pos, SoundEvents.GENERIC_EXPLODE, SoundSource.WEATHER, 2.0f, 0.65f);
                city.sendParticles(ParticleTypes.EXPLOSION_EMITTER,
                        ev.pos.getX() + 0.5, ev.pos.getY() + 0.5, ev.pos.getZ() + 0.5,
                        1, 0, 0, 0, 0);
                broadcastWithWaypoint(city.getServer(),
                        "§6[104.2 FM] §aАирдроп #" + ev.id
                                + " приземлился у §fX≈" + ev.approxX + ", Z≈" + ev.approxZ
                                + "§a. Разблокировка: §e" + config.airdropUnlockSeconds() + " сек§a.",
                        "Аирдроп #" + ev.id, ev.pos);
                updateAirdropBossBar(city, ev, now);
            }
            case CONVOY -> {
                placeLootChest(city, ev.pos, MILITARY_LOOT, "§eЯщик конвоя #" + ev.id);
                spawnSoldiers(city, ev.pos, 2);
                spawnWave(city, ev.pos, 5, false);
                city.playSound(null, ev.pos, SoundEvents.IRON_GOLEM_HURT, SoundSource.HOSTILE, 1.6f, 0.6f);
                broadcastWithWaypoint(city.getServer(),
                        "§6[104.2 FM] §eРазбитый конвой #" + ev.id
                                + " найден около §fX≈" + ev.approxX + ", Z≈" + ev.approxZ + "§e.",
                        "Конвой #" + ev.id, ev.pos);
            }
            case SOS -> {
                placeLootChest(city, ev.pos, MEDICAL_LOOT, "§cМедицинский схрон SOS #" + ev.id);
                spawnWave(city, ev.pos, 7, false);
                city.playSound(null, ev.pos, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 2.0f, 0.55f);
                broadcastWithWaypoint(city.getServer(),
                        "§6[104.2 FM] §cСигнал SOS #" + ev.id
                                + " у §fX≈" + ev.approxX + ", Z≈" + ev.approxZ + "§c. Осторожно: много заражённых!",
                        "SOS #" + ev.id, ev.pos);
            }
            case WAVE -> {
                spawnWave(city, ev.pos, 10, true);
                city.playSound(null, ev.pos, SoundEvents.RAID_HORN.get(), SoundSource.HOSTILE, 2.5f, 0.75f);
                broadcast(city.getServer(), Component.literal("§6[104.2 FM] §cСирена сработала у §fX≈"
                        + ev.approxX + ", Z≈" + ev.approxZ + "§c — волна зомби!"));
            }
        }
    }

    private void placeAirdropCrate(ServerLevel city, BlockPos pos, ResourceLocation table, String customName, boolean locked) {
        city.setBlock(pos, ModBlocks.AIRDROP_CRATE.get().defaultBlockState().setValue(AirdropCrateBlock.LOCKED, locked), 3);
        if (city.getBlockEntity(pos) instanceof AirdropCrateBlockEntity crate) {
            crate.setCustomName(Component.literal(customName));
            crate.setLootTable(table, random.nextLong());
            crate.setChanged();
        }
    }

    private void placeLootChest(ServerLevel city, BlockPos pos, ResourceLocation table, String customName) {
        city.setBlock(pos, Blocks.CHEST.defaultBlockState(), 3);
        if (city.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity chest) {
            chest.setCustomName(Component.literal(customName));
            chest.setLootTable(table, random.nextLong());
            chest.setChanged();
        }
    }

    private List<SyncEventZonesPacket.Zone> buildZones(MinecraftServer server) {
        ServerLevel city = server.getLevel(CITY_KEY);
        long now = city == null ? 0L : city.getGameTime();
        List<SyncEventZonesPacket.Zone> list = new ArrayList<>();
        for (EventData.ActiveEvent ev : EventData.get(server).active()) {
            if (ev.type == EventType.WAVE) {
                continue;
            }
            int cx = ev.phase == EventData.Phase.WARNING ? (ev.approxX >> 4) : (ev.pos.getX() >> 4);
            int cz = ev.phase == EventData.Phase.WARNING ? (ev.approxZ >> 4) : (ev.pos.getZ() >> 4);
            int radius = ev.phase == EventData.Phase.WARNING ? 2 : 1; // 5x5 warning, 3x3 active!
            int state;
            if (ev.phase == EventData.Phase.WARNING) {
                state = SyncEventZonesPacket.STATE_WARNING;
            } else if (ev.type == EventType.AIRDROP && now < ev.unlockGameTime) {
                state = SyncEventZonesPacket.STATE_LOCKED;
            } else {
                state = SyncEventZonesPacket.STATE_UNLOCKED;
            }
            list.add(new SyncEventZonesPacket.Zone(
                    ev.id, ev.type.id(), ev.type.displayName() + " #" + ev.id,
                    cx, cz, radius, state));
        }
        return list;
    }

    private void syncZones(MinecraftServer server) {
        ModNetwork.sendZonesToAll(server, buildZones(server));
    }

    private void spawnSoldiers(ServerLevel city, BlockPos center, int count) {
        EntityType<?> soldierType = BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.fromNamespaceAndPath("biomesoldiers", "swat_soldier")).orElse(EntityType.ZOMBIE);
        for (int i = 0; i < count; i++) {
            spawnMobNear(city, center, soldierType, 3, 7);
        }
    }

    private void spawnWave(ServerLevel city, BlockPos center, int count, boolean includeRunners) {
        EntityType<?> runnerType = includeRunners
                ? BuiltInRegistries.ENTITY_TYPE.getOptional(
                    ResourceLocation.fromNamespaceAndPath("zombies_plus", "runner_zombie")).orElse(EntityType.ZOMBIE)
                : EntityType.ZOMBIE;
        for (int i = 0; i < count; i++) {
            EntityType<?> type = (includeRunners && i % 3 == 0) ? runnerType : EntityType.ZOMBIE;
            spawnMobNear(city, center, type, 4, 11);
        }
    }

    private void spawnMobNear(ServerLevel city, BlockPos center, EntityType<?> type, int minR, int maxR) {
        for (int attempt = 0; attempt < 6; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            int dist = minR + random.nextInt(Math.max(1, maxR - minR + 1));
            int x = center.getX() + (int) Math.round(Math.cos(angle) * dist);
            int z = center.getZ() + (int) Math.round(Math.sin(angle) * dist);
            int y = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos spawnPos = new BlockPos(x, y, z);
            if (!city.getBlockState(spawnPos.below()).isSolid()) {
                continue;
            }
            var entity = type.create(city);
            if (entity == null) {
                return;
            }
            entity.moveTo(x + 0.5, y, z + 0.5, random.nextFloat() * 360f, 0f);
            if (entity instanceof net.minecraft.world.entity.Mob mob) {
                mob.finalizeSpawn(city, city.getCurrentDifficultyAt(spawnPos), MobSpawnType.EVENT, null, null);
                mob.setPersistenceRequired();
            }
            city.addFreshEntity(entity);
            return;
        }
    }

    private BlockPos findSafeSpot(ServerLevel city, ServerPlayer anchor) {
        int baseX = anchor != null && anchor.serverLevel() == city ? anchor.getBlockX() : 117;
        int baseZ = anchor != null && anchor.serverLevel() == city ? anchor.getBlockZ() : 237;
        for (int attempt = 0; attempt < 18; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            int dist = config.nearPlayerMinBlocks()
                    + random.nextInt(Math.max(1, config.nearPlayerMaxBlocks() - config.nearPlayerMinBlocks() + 1));
            int x = Math.max(config.cityMinX(), Math.min(config.cityMaxX(),
                    baseX + (int) Math.round(Math.cos(angle) * dist)));
            int z = Math.max(config.cityMinZ(), Math.min(config.cityMaxZ(),
                    baseZ + (int) Math.round(Math.sin(angle) * dist)));
            if (!city.hasChunkAt(new BlockPos(x, 64, z))) {
                continue;
            }
            int y = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (y <= city.getMinBuildHeight() + 2 || y >= city.getMaxBuildHeight() - 4) {
                continue;
            }
            BlockPos pos = new BlockPos(x, y, z);
            BlockState below = city.getBlockState(pos.below());
            if (!below.isSolid() || !below.getFluidState().isEmpty()) {
                continue;
            }
            if (!city.getBlockState(pos).isAir() || !city.getBlockState(pos.above()).isAir()) {
                continue;
            }
            if (claims != null && claims.at(city, pos) != ClaimProtection.State.UNCLAIMED) {
                continue;
            }
            return pos;
        }
        LogUtils.getLogger().warn("Could not find a safe event spot near {}, {} in zombieworld:city", baseX, baseZ);
        return null;
    }

    private static void broadcastWithWaypoint(MinecraftServer server, String text, String label, BlockPos pos) {
        String safeLabel = label.replace(":", " ").replace("[", "").replace("]", "");
        String shareText = "xaero-waypoint:" + safeLabel + ":A:"
                + pos.getX() + ":" + pos.getY() + ":" + pos.getZ()
                + ":14:false:0:Internal-dim%zombieworld$city-waypoints";
        Component btn = Component.literal(" [Метка на карту]")
                .withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, shareText))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.literal("Координаты: " + pos.getX() + " " + pos.getY() + " " + pos.getZ()))));
        broadcast(server, Component.literal(text).append(btn));
    }

    private static void broadcast(MinecraftServer server, Component msg) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(msg);
        }
        server.sendSystemMessage(msg);
    }
}
