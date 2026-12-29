package dev.zombieworld.events;

import com.mojang.logging.LogUtils;
import dev.zombieworld.blocks.AirdropCrateBlock;
import dev.zombieworld.blocks.AirdropCrateBlockEntity;
import dev.zombieworld.blocks.EventCrateBlockEntity;
import dev.zombieworld.blocks.ModBlocks;
import dev.zombieworld.blocks.SirenBoxBlock;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.loot.ClaimProtection;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncEventZonesPacket;
import dev.zombieworld.pda.PdaManager;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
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
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.joml.Vector3f;

public final class EventManager {
    public static final ResourceLocation CITY_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "city");
    private static final ResourceKey<Level> CITY_KEY = ResourceKey.create(Registries.DIMENSION, CITY_ID);
    private static final ResourceLocation RARE_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_rare");
    private static final ResourceLocation MILITARY_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_military");
    private static final ResourceLocation MEDICAL_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_medical");
    private static final ResourceLocation RUBLE_50_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_50");
    private static final ResourceLocation FIRST_AID_ID = ResourceLocation.fromNamespaceAndPath("marbledsfirstaid", "first_aid_kit");

    private static final double BOSSBAR_RANGE_SQ = 280.0 * 280.0;
    private static final double GUARD_LEASH_BLOCKS = 18.0;
    private static final int SIREN_MAX_EXTRA_WAVES = 5;
    private static final long SIREN_WAVE_INTERVAL_TICKS = 360L; // 18s
    private static final long MARKET_DROP_LIFETIME_TICKS = 3600L; // 3 min auto-cleanup
    private static final int BORDER_WARN_MARGIN = 64;
    private static final String AIRDROP_VISUAL_TAG = "zombieworld_airdrop_visual";
    private static final String GUARD_ID_TAG = "zw_guard_id";
    private static final String GUARD_POS_TAG = "zw_guard_pos";
    private static final String ELITE_TAG = "zw_elite";
    private static final ResourceLocation RUBLE_10_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_10");

    private static final DustParticleOptions RED_SMOKE = new DustParticleOptions(new Vector3f(1.0f, 0.16f, 0.16f), 1.8f);
    private static final DustParticleOptions GREEN_SMOKE = new DustParticleOptions(new Vector3f(0.18f, 0.92f, 0.35f), 1.8f);
    private static final DustParticleOptions AMBER_SPARK = new DustParticleOptions(new Vector3f(1.0f, 0.72f, 0.12f), 1.4f);

    private static final class ActiveFlare {
        final ResourceKey<Level> dimension;
        final BlockPos pos;
        final boolean isGreen;
        long expireGameTime;
        int lastLureSec;

        ActiveFlare(ResourceKey<Level> dimension, BlockPos pos, boolean isGreen, long expireGameTime) {
            this.dimension = dimension;
            this.pos = pos;
            this.isGreen = isGreen;
            this.expireGameTime = expireGameTime;
            this.lastLureSec = -1;
        }
    }

    private static final class MarketDrop {
        final int fakeZoneId;
        final BlockPos target;
        final List<ItemStack> cargo;
        final String label;
        double y;
        boolean landed;
        long expireGameTime;
        final List<UUID> visualIds = new ArrayList<>();

        MarketDrop(int fakeZoneId, BlockPos target, List<ItemStack> cargo, String label, double startY) {
            this.fakeZoneId = fakeZoneId;
            this.target = target;
            this.cargo = cargo;
            this.label = label;
            this.y = startY;
            this.landed = false;
            this.expireGameTime = Long.MAX_VALUE;
        }
    }

    private static EventManager instance;

    private final Random random = new Random();
    private final Map<Integer, ServerBossEvent> bossBars = new HashMap<>();
    private final Map<Integer, Double> droppingY = new HashMap<>();
    private final Map<Integer, List<UUID>> dropVisuals = new HashMap<>();
    private final Map<UUID, Long> borderWarnCooldown = new HashMap<>();
    private final List<ActiveFlare> activeFlares = new ArrayList<>();
    private final List<MarketDrop> marketDrops = new ArrayList<>();
    private EventConfig config = EventConfig.DEFAULT;
    private ClaimProtection claims;
    private int tickCounter = 0;
    private int nextMarketZoneId = 90000;

    public static void setInstance(EventManager manager) {
        instance = manager;
    }

    public static EventManager instance() {
        return instance;
    }

    public void registerCommands(RegisterCommandsEvent event) {
        EventCommands.register(event.getDispatcher(), this);
    }

    public void serverStarted(ServerStartedEvent event) {
        config = EventConfig.load();
        claims = new ClaimProtection();
        hideLegacyZombieKillsSidebar(event.getServer());
        scheduleNextIfUnset(event.getServer());
        syncZones(event.getServer());
    }

    private static void hideLegacyZombieKillsSidebar(MinecraftServer server) {
        var sb = server.getScoreboard();
        var obj = sb.getDisplayObjective(1); // 1 = sidebar slot
        if (obj != null && (obj.getName().equals("zKills")
                || obj.getDisplayName().getString().contains("Zombie Kills"))) {
            sb.setDisplayObjective(1, null);
        }
    }

    public void onEntityDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Zombie z) || z.level().isClientSide) {
            return;
        }
        if (!z.getPersistentData().getBoolean(ELITE_TAG)) {
            return;
        }
        Item r50 = BuiltInRegistries.ITEM.getOptional(RUBLE_50_ID).orElse(null);
        Item r10 = BuiltInRegistries.ITEM.getOptional(RUBLE_10_ID).orElse(null);
        if (r50 != null) {
            z.spawnAtLocation(new ItemStack(r50, 1));
        }
        if (r10 != null) {
            z.spawnAtLocation(new ItemStack(r10, 2));
        }
    }

    public void serverStopping(ServerStoppingEvent event) {
        ServerLevel city = event.getServer().getLevel(CITY_KEY);
        if (city != null) {
            for (int id : List.copyOf(dropVisuals.keySet())) {
                discardDropVisuals(city, id);
            }
            for (MarketDrop md : marketDrops) {
                for (UUID uuid : md.visualIds) {
                    Entity e = city.getEntity(uuid);
                    if (e != null) {
                        e.discard();
                    }
                }
            }
        }
        for (ServerBossEvent bar : bossBars.values()) {
            bar.removeAllPlayers();
        }
        bossBars.clear();
        droppingY.clear();
        dropVisuals.clear();
        marketDrops.clear();
        borderWarnCooldown.clear();
        activeFlares.clear();
        claims = null;
    }

    public void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            hideLegacyZombieKillsSidebar(player.server);
            ModNetwork.sendZonesToPlayer(player, buildZones(player.server));
        }
    }

    public void reloadConfig() {
        config = EventConfig.load();
    }

    public EventConfig config() {
        return config;
    }

    public void onEventsStopped(MinecraftServer server, List<EventData.ActiveEvent> stopped) {
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city != null) {
            for (EventData.ActiveEvent ev : stopped) {
                discardDropVisuals(city, ev.id);
                cleanupEventWorld(city, ev);
            }
        }
        EventData data = EventData.get(server);
        var aliveIds = data.active().stream().map(e -> e.id).toList();
        bossBars.entrySet().removeIf(entry -> {
            if (!aliveIds.contains(entry.getKey())) {
                entry.getValue().removeAllPlayers();
                return true;
            }
            return false;
        });
        droppingY.keySet().removeIf(id -> !aliveIds.contains(id));
        syncZones(server);
    }

    public boolean useGreenFlare(ServerLevel level, ServerPlayer player) {
        if (!level.dimension().location().equals(CITY_ID)) {
            player.displayClientMessage(Component.literal("§cЗелёную шашку можно использовать только в городе (zombieworld:city)."), true);
            return false;
        }
        // Green flare calls a CLOSE, FAST airdrop (25s warning, 18-45 blocks away)!
        BlockPos spot = findNearSpot(level, player.blockPosition(), 18, 45, false);
        if (spot == null) {
            spot = findSafeSpot(level, player);
        }
        if (spot == null) {
            player.displayClientMessage(Component.literal("§cНет безопасной зоны для сброса аирдропа поблизости."), true);
            return false;
        }
        long now = level.getGameTime();
        long trigger = now + 25L * 20L;
        long unlock = trigger + config.airdropUnlockSeconds() * 20L;
        long expire = trigger + config.cleanupMinutes() * 1200L;
        EventData data = EventData.get(level.getServer());
        EventData.ActiveEvent ev = new EventData.ActiveEvent(
                data.nextId(), EventType.AIRDROP, spot, spot.getX(), spot.getZ(),
                EventData.Phase.WARNING, trigger, unlock, expire);
        data.add(ev);
        activeFlares.add(new ActiveFlare(level.dimension(), player.blockPosition(), true, now + 240L));
        level.playSound(null, player.blockPosition(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 1.4f, 0.7f);
        broadcast(level.getServer(), Component.literal(
                "§6[104.2 FM] §aСигнал зелёной шашки принят! Сброс через §e25 сек §aрядом с вами (§f"
                        + spot.getX() + " " + spot.getY() + " " + spot.getZ() + "§a)."));
        syncZones(level.getServer());
        return true;
    }

    public boolean useRedFlare(ServerLevel level, ServerPlayer player) {
        BlockPos pos = player.blockPosition();
        activeFlares.add(new ActiveFlare(level.dimension(), pos, false, level.getGameTime() + 400L));
        level.playSound(null, pos, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 1.4f, 0.55f);
        player.displayClientMessage(Component.literal("§cКрасная шашка зажжена — заражённые идут на дым!"), true);
        lureZombiesTo(level, pos, 36.0);
        return true;
    }

    private void lureZombiesTo(ServerLevel level, BlockPos pos, double radius) {
        AABB box = new AABB(pos).inflate(radius, 14.0, radius);
        List<Monster> mobs = level.getEntitiesOfClass(Monster.class, box, Monster::isAlive);
        for (Monster mob : mobs) {
            mob.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 1.25);
        }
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
        MinecraftServer server = event.getServer();

        if (!droppingY.isEmpty() || !marketDrops.isEmpty()) {
            tickSkyDrops(server);
            tickMarketDrops(server);
        }

        if (++tickCounter < 20) {
            return;
        }
        tickCounter = 0;

        tickFlares(server);

        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null) {
            return;
        }
        enforceCityBorder(city);
        long now = city.getGameTime();
        EventData data = EventData.get(server);
        boolean zonesChanged = false;

        // Auto-expire landed market parcel crates cleanly so the city doesn't get littered
        List<MarketDrop> expiredDrops = new ArrayList<>();
        for (MarketDrop md : marketDrops) {
            if (md.landed && now >= md.expireGameTime) {
                clearAndRemoveBlock(city, md.target);
                expiredDrops.add(md);
                zonesChanged = true;
            }
        }
        marketDrops.removeAll(expiredDrops);

        List<EventData.ActiveEvent> toRemove = new ArrayList<>();
        for (EventData.ActiveEvent ev : List.copyOf(data.active())) {
            if (ev.phase == EventData.Phase.WARNING) {
                if (now >= ev.triggerGameTime) {
                    activateEvent(city, ev, now);
                    data.markDirty();
                    zonesChanged = true;
                }
                continue;
            }

            if (ev.type == EventType.AIRDROP && !ev.landed && !droppingY.containsKey(ev.id)) {
                landAirdrop(city, ev, now);
                data.markDirty();
                zonesChanged = true;
            }

            if (city.hasChunkAt(ev.pos)) {
                tickActiveVisuals(city, ev, now);
                if (now % 40L == 0L) {
                    enforceGuardLeash(city, ev);
                }
                if (ev.type == EventType.AIRDROP && ev.landed && !ev.unlockAnnounced && now >= ev.unlockGameTime) {
                    ev.unlockAnnounced = true;
                    unlockAirdropCrate(city, ev);
                    data.markDirty();
                    zonesChanged = true;
                    broadcast(server, Component.literal(
                            "§6[104.2 FM] §aАирдроп #" + ev.id + " разблокирован! Координаты: §f"
                                    + ev.pos.getX() + " " + ev.pos.getY() + " " + ev.pos.getZ()));
                    city.playSound(null, ev.pos, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.5f, 0.9f);
                }
                if (ev.type == EventType.SOS && (now / 20L) % 6L == 0L) {
                    city.playSound(null, ev.pos, SoundEvents.NOTE_BLOCK_PLING.get(), SoundSource.BLOCKS, 1.4f, 0.65f);
                }
                if (ev.type == EventType.WAVE && !ev.sirenDisabled) {
                    if (ev.wavesSpawned < SIREN_MAX_EXTRA_WAVES && now - ev.lastWaveTick >= SIREN_WAVE_INTERVAL_TICKS) {
                        ev.lastWaveTick = now;
                        ev.wavesSpawned++;
                        spawnWave(city, ev.pos, 4, true, false, ev.wavesSpawned == 2 ? 1 : 0, ev.id);
                        data.markDirty();
                    }
                    if ((now / 20L) % 8L == 0L) {
                        city.playSound(null, ev.pos, SoundEvents.RAID_HORN.get(), SoundSource.HOSTILE, 2.0f, 0.72f);
                    }
                }
            }

            updateEventBossBar(city, ev, now);

            if (now >= ev.expireGameTime) {
                toRemove.add(ev);
                cleanupEventWorld(city, ev);
                removeBossBar(ev.id);
                droppingY.remove(ev.id);
                broadcast(server, Component.literal(
                        "§7[104.2 FM] Сигнал события «" + ev.type.displayName() + " #" + ev.id + "» угас."));
                zonesChanged = true;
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

    private void enforceGuardLeash(ServerLevel city, EventData.ActiveEvent ev) {
        AABB box = new AABB(ev.pos).inflate(48.0, 20.0, 48.0);
        List<Mob> guards = city.getEntitiesOfClass(Mob.class, box,
                m -> m.isAlive() && m.getPersistentData().getInt(GUARD_ID_TAG) == ev.id);
        double maxDistSq = GUARD_LEASH_BLOCKS * GUARD_LEASH_BLOCKS;
        for (Mob guard : guards) {
            double distSq = guard.blockPosition().distSqr(ev.pos);
            if (distSq > maxDistSq && (guard.getTarget() == null
                    || guard.getTarget().blockPosition().distSqr(ev.pos) > maxDistSq * 1.4)) {
                guard.getNavigation().moveTo(ev.pos.getX() + 0.5, ev.pos.getY(), ev.pos.getZ() + 0.5, 1.15);
            }
        }
    }

    private void enforceCityBorder(ServerLevel city) {
        long now = city.getGameTime();
        int minX = config.cityMinX();
        int maxX = config.cityMaxX();
        int minZ = config.cityMinZ();
        int maxZ = config.cityMaxZ();
        for (ServerPlayer player : city.players()) {
            if (player.isSpectator()) {
                continue;
            }
            double x = player.getX();
            double z = player.getZ();
            boolean out = x < minX || x > maxX || z < minZ || z > maxZ;
            if (out) {
                double safeX = Math.max(minX + 4, Math.min(maxX - 4, x));
                double safeZ = Math.max(minZ + 4, Math.min(maxZ - 4, z));
                int groundY = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) safeX, (int) safeZ);
                double safeY = Math.max(player.getY(), groundY + 0.1);
                player.teleportTo(city, safeX, safeY, safeZ, player.getYRot(), player.getXRot());
                player.playNotifySound(SoundEvents.NOTE_BLOCK_BASS.get(), SoundSource.PLAYERS, 1.0f, 0.55f);
                player.displayClientMessage(Component.literal("§c[Периметр] Граница города — дальше радиационная зона!"), true);
                borderWarnCooldown.put(player.getUUID(), now + 60L);
            } else {
                double distEdge = Math.min(Math.min(x - minX, maxX - x), Math.min(z - minZ, maxZ - z));
                if (distEdge <= BORDER_WARN_MARGIN) {
                    long nextAllowed = borderWarnCooldown.getOrDefault(player.getUUID(), 0L);
                    if (now >= nextAllowed) {
                        player.displayClientMessage(Component.literal(
                                "§e[Периметр] До границы города ~" + (int) Math.max(1, distEdge) + " м"), true);
                        borderWarnCooldown.put(player.getUUID(), now + 80L);
                    }
                }
            }
        }
    }

    private void spawnDropVisuals(ServerLevel city, EventData.ActiveEvent ev, double y) {
        discardDropVisuals(city, ev.id);
        double cx = ev.pos.getX() + 0.5;
        double cz = ev.pos.getZ() + 0.5;
        List<UUID> ids = new ArrayList<>(6);
        // Crate (1.0x1.0)
        addDisplayPart(city, ids, cx, y, cz,
                "zombieworld:airdrop_crate", Map.of("locked", "true"),
                -0.5f, 0.0f, -0.5f, 1.0f, 1.0f, 1.0f, 1.2f);
        // BIG military parachute canopy (4.4 x 0.45 x 4.4)
        addDisplayPart(city, ids, cx, y, cz,
                "minecraft:white_wool", Map.of(),
                -2.2f, 3.65f, -2.2f, 4.4f, 0.45f, 4.4f, 0.0f);
        // Taller stretched shroud cords
        float cord = 0.09f;
        addDisplayPart(city, ids, cx, y, cz, "minecraft:gray_concrete", Map.of(),
                -0.46f, 0.9f, -0.46f, cord, 2.85f, cord, 0.0f);
        addDisplayPart(city, ids, cx, y, cz, "minecraft:gray_concrete", Map.of(),
                0.37f, 0.9f, -0.46f, cord, 2.85f, cord, 0.0f);
        addDisplayPart(city, ids, cx, y, cz, "minecraft:gray_concrete", Map.of(),
                -0.46f, 0.9f, 0.37f, cord, 2.85f, cord, 0.0f);
        addDisplayPart(city, ids, cx, y, cz, "minecraft:gray_concrete", Map.of(),
                0.37f, 0.9f, 0.37f, cord, 2.85f, cord, 0.0f);
        dropVisuals.put(ev.id, ids);
    }

    private void addDisplayPart(ServerLevel city, List<UUID> out, double x, double y, double z,
                                String blockName, Map<String, String> props,
                                float tx, float ty, float tz, float sx, float sy, float sz,
                                float shadowRadius) {
        Display.BlockDisplay entity = EntityType.BLOCK_DISPLAY.create(city);
        if (entity == null) {
            return;
        }
        CompoundTag nbt = new CompoundTag();
        CompoundTag blockState = new CompoundTag();
        blockState.putString("Name", blockName);
        if (!props.isEmpty()) {
            CompoundTag p = new CompoundTag();
            props.forEach(p::putString);
            blockState.put("Properties", p);
        }
        nbt.put("block_state", blockState);
        CompoundTag transform = new CompoundTag();
        transform.put("translation", floatList(tx, ty, tz));
        transform.put("left_rotation", floatList(0f, 0f, 0f, 1f));
        transform.put("scale", floatList(sx, sy, sz));
        transform.put("right_rotation", floatList(0f, 0f, 0f, 1f));
        nbt.put("transformation", transform);
        nbt.putFloat("view_range", 4.5f);
        nbt.putFloat("shadow_radius", shadowRadius);
        nbt.putFloat("shadow_strength", shadowRadius > 0 ? 0.7f : 0.0f);
        entity.load(nbt);
        entity.moveTo(x, y, z, 0f, 0f);
        entity.addTag(AIRDROP_VISUAL_TAG);
        city.addFreshEntity(entity);
        out.add(entity.getUUID());
    }

    private static ListTag floatList(float... values) {
        ListTag list = new ListTag();
        for (float v : values) {
            list.add(FloatTag.valueOf(v));
        }
        return list;
    }

    private void moveDropVisuals(ServerLevel city, int id, double cx, double y, double cz) {
        List<UUID> ids = dropVisuals.get(id);
        if (ids == null) {
            return;
        }
        for (UUID uuid : ids) {
            Entity e = city.getEntity(uuid);
            if (e != null) {
                e.setPos(cx, y, cz);
            }
        }
    }

    private void discardDropVisuals(ServerLevel city, int id) {
        List<UUID> ids = dropVisuals.remove(id);
        if (ids == null) {
            return;
        }
        for (UUID uuid : ids) {
            Entity e = city.getEntity(uuid);
            if (e != null) {
                e.discard();
            }
        }
    }

    private void tickSkyDrops(MinecraftServer server) {
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null) {
            droppingY.clear();
            dropVisuals.clear();
            return;
        }
        long now = city.getGameTime();
        EventData data = EventData.get(server);
        boolean changed = false;
        List<Integer> finished = new ArrayList<>();
        for (var entry : List.copyOf(droppingY.entrySet())) {
            int id = entry.getKey();
            EventData.ActiveEvent ev = data.active().stream().filter(e -> e.id == id).findFirst().orElse(null);
            if (ev == null || ev.landed || !city.hasChunkAt(ev.pos)) {
                discardDropVisuals(city, id);
                finished.add(id);
                continue;
            }
            // Slower majestic descent (0.28 blocks/tick from +75 => ~13.4s!)
            double y = entry.getValue() - 0.28;
            double cx = ev.pos.getX() + 0.5;
            double cz = ev.pos.getZ() + 0.5;
            if (y <= ev.pos.getY()) {
                discardDropVisuals(city, id);
                landAirdrop(city, ev, now);
                data.markDirty();
                changed = true;
                finished.add(id);
            } else {
                droppingY.put(id, y);
                moveDropVisuals(city, id, cx, y, cz);
                int step = (int) Math.round(y * 3.0);
                if (step % 2 == 0) {
                    city.sendParticles(ParticleTypes.CLOUD, cx, y + 3.9, cz, 7, 1.3, 0.25, 1.3, 0.01);
                    city.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, cx, y + 0.4, cz, 4, 0.25, 0.2, 0.25, 0.02);
                }
                if (step % 15 == 0) {
                    city.playSound(null, cx, y, cz, SoundEvents.PHANTOM_FLAP, SoundSource.WEATHER, 1.8f, 0.55f);
                }
            }
        }
        for (int id : finished) {
            droppingY.remove(id);
        }
        if (changed) {
            syncZones(server);
        }
    }

    private void tickFlares(MinecraftServer server) {
        if (activeFlares.isEmpty()) {
            return;
        }
        List<ActiveFlare> expired = new ArrayList<>();
        for (ActiveFlare flare : activeFlares) {
            ServerLevel level = server.getLevel(flare.dimension);
            if (level == null || level.getGameTime() >= flare.expireGameTime) {
                expired.add(flare);
                continue;
            }
            if (!level.hasChunkAt(flare.pos)) {
                continue;
            }
            DustParticleOptions dust = flare.isGreen ? GREEN_SMOKE : RED_SMOKE;
            level.sendParticles(dust,
                    flare.pos.getX() + 0.5, flare.pos.getY() + 0.6, flare.pos.getZ() + 0.5,
                    12, 0.35, 1.4, 0.35, 0.02);
            level.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE,
                    flare.pos.getX() + 0.5, flare.pos.getY() + 1.0, flare.pos.getZ() + 0.5,
                    5, 0.2, 1.1, 0.2, 0.03);
            if (!flare.isGreen) {
                int sec = (int) (level.getGameTime() / 20L);
                if (sec != flare.lastLureSec && sec % 2 == 0) {
                    flare.lastLureSec = sec;
                    lureZombiesTo(level, flare.pos, 36.0);
                }
            }
        }
        activeFlares.removeAll(expired);
    }

    private void tickActiveVisuals(ServerLevel city, EventData.ActiveEvent ev, long now) {
        switch (ev.type) {
            case AIRDROP -> {
                if (!ev.landed) {
                    return;
                }
                city.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE,
                        ev.pos.getX() + 0.5, ev.pos.getY() + 1.25, ev.pos.getZ() + 0.5,
                        5, 0.2, 1.0, 0.2, 0.02);
                if (!ev.unlockAnnounced) {
                    city.sendParticles(ParticleTypes.FLAME,
                            ev.pos.getX() + 0.5, ev.pos.getY() + 1.15, ev.pos.getZ() + 0.5,
                            2, 0.15, 0.1, 0.15, 0.01);
                }
            }
            case CONVOY -> {
                city.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                        ev.pos.getX() + 0.5, ev.pos.getY() + 1.2, ev.pos.getZ() + 0.5,
                        4, 0.25, 0.9, 0.25, 0.02);
                city.sendParticles(AMBER_SPARK,
                        ev.pos.getX() + 0.5, ev.pos.getY() + 1.15, ev.pos.getZ() + 0.5,
                        3, 0.2, 0.15, 0.2, 0.01);
            }
            case SOS -> {
                city.sendParticles(RED_SMOKE,
                        ev.pos.getX() + 0.5, ev.pos.getY() + 1.2, ev.pos.getZ() + 0.5,
                        5, 0.2, 0.9, 0.2, 0.02);
                city.sendParticles(ParticleTypes.END_ROD,
                        ev.pos.getX() + 0.5, ev.pos.getY() + 1.3, ev.pos.getZ() + 0.5,
                        2, 0.25, 0.3, 0.25, 0.01);
            }
            case WAVE -> {
                if (!ev.sirenDisabled) {
                    city.sendParticles(RED_SMOKE,
                            ev.pos.getX() + 0.5, ev.pos.getY() + 1.35, ev.pos.getZ() + 0.5,
                            6, 0.25, 0.6, 0.25, 0.02);
                    city.sendParticles(ParticleTypes.SMOKE,
                            ev.pos.getX() + 0.5, ev.pos.getY() + 1.1, ev.pos.getZ() + 0.5,
                            3, 0.2, 0.2, 0.2, 0.01);
                }
            }
        }
    }

    private void unlockAirdropCrate(ServerLevel city, EventData.ActiveEvent ev) {
        BlockState state = city.getBlockState(ev.pos);
        if (state.is(ModBlocks.AIRDROP_CRATE.get())) {
            city.setBlock(ev.pos, state.setValue(AirdropCrateBlock.LOCKED, false), 3);
        }
    }

    private void clearAndRemoveBlock(ServerLevel city, BlockPos pos) {
        if (!city.hasChunkAt(pos)) {
            return;
        }
        BlockEntity be = city.getBlockEntity(pos);
        if (be instanceof Container c) {
            c.clearContent();
        }
        BlockState st = city.getBlockState(pos);
        if (st.is(ModBlocks.AIRDROP_CRATE.get()) || st.is(ModBlocks.CONVOY_CRATE.get())
                || st.is(ModBlocks.MEDICAL_CRATE.get()) || st.is(ModBlocks.SIREN_BOX.get())
                || st.is(Blocks.CAMPFIRE) || st.is(Blocks.IRON_BARS)
                || st.is(Blocks.COBBLESTONE_WALL) || st.is(Blocks.RED_CARPET)
                || st.is(Blocks.REDSTONE_TORCH) || st.is(Blocks.LANTERN)) {
            city.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private void cleanupEventWorld(ServerLevel city, EventData.ActiveEvent ev) {
        if (!city.hasChunkAt(ev.pos)) {
            return;
        }
        clearAndRemoveBlock(city, ev.pos);
        for (BlockPos debrisPos : ev.debris) {
            clearAndRemoveBlock(city, debrisPos);
        }
        ev.debris.clear();
    }

    private void updateEventBossBar(ServerLevel city, EventData.ActiveEvent ev, long now) {
        ServerBossEvent bar = bossBars.computeIfAbsent(ev.id, id -> {
            BossEvent.BossBarColor color = switch (ev.type) {
                case AIRDROP -> BossEvent.BossBarColor.YELLOW;
                case CONVOY -> BossEvent.BossBarColor.BLUE;
                case SOS -> BossEvent.BossBarColor.WHITE;
                case WAVE -> BossEvent.BossBarColor.RED;
            };
            return new ServerBossEvent(Component.literal(ev.type.displayName() + " #" + id),
                    color, BossEvent.BossBarOverlay.NOTCHED_10);
        });

        String coords = " [" + ev.pos.getX() + " " + ev.pos.getY() + " " + ev.pos.getZ() + "]";
        switch (ev.type) {
            case AIRDROP -> {
                if (!ev.landed) {
                    bar.setColor(BossEvent.BossBarColor.YELLOW);
                    bar.setProgress(1.0f);
                    bar.setName(Component.literal("Аирдроп #" + ev.id + " • СНИЖАЕТСЯ!" + coords));
                } else {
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
                        bar.setName(Component.literal("Аирдроп #" + ev.id + " • ОТКРЫТ" + coords));
                    }
                }
            }
            case CONVOY -> {
                bar.setColor(BossEvent.BossBarColor.BLUE);
                bar.setProgress(remainingRatio(ev, now));
                bar.setName(Component.literal("Конвой #" + ev.id + " • Охраняемый груз" + coords));
            }
            case SOS -> {
                bar.setColor(BossEvent.BossBarColor.WHITE);
                bar.setProgress(remainingRatio(ev, now));
                bar.setName(Component.literal("SOS #" + ev.id + " • Мед. лагерь" + coords));
            }
            case WAVE -> {
                bar.setColor(BossEvent.BossBarColor.RED);
                bar.setProgress(Math.max(0.1f, 1.0f - ((float) ev.wavesSpawned / (float) SIREN_MAX_EXTRA_WAVES)));
                bar.setName(Component.literal("Сирена #" + ev.id + " • Отключи рубильник!" + coords));
            }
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

    private float remainingRatio(EventData.ActiveEvent ev, long now) {
        long total = Math.max(20L, config.cleanupMinutes() * 1200L);
        long left = Math.max(0L, ev.expireGameTime - now);
        return Math.min(1.0f, Math.max(0.0f, (float) left / (float) total));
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
        for (EventData.ActiveEvent ev : List.copyOf(data.active())) {
            if (ev.phase != EventData.Phase.ACTIVE || !ev.pos.equals(pos)) {
                continue;
            }
            if (ev.type == EventType.AIRDROP && ev.landed) {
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
            if (ev.type == EventType.WAVE && !ev.sirenDisabled) {
                BlockState state = level.getBlockState(pos);
                if (state.is(ModBlocks.SIREN_BOX.get()) && state.getValue(SirenBoxBlock.ACTIVE)) {
                    ev.sirenDisabled = true;
                    level.playSound(null, pos, SoundEvents.BEACON_DEACTIVATE, SoundSource.BLOCKS, 1.8f, 0.85f);
                    level.playSound(null, pos, SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.2f, 1.1f);
                    level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING,
                            pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 25, 0.5, 0.7, 0.5, 0.25);
                    giveSirenReward(player);
                    cleanupEventWorld(level, ev);
                    removeBossBar(ev.id);
                    data.remove(ev);
                    broadcast(level.getServer(), Component.literal(
                            "§6[104.2 FM] §aСирена #" + ev.id + " отключена игроком §f"
                                    + player.getGameProfile().getName() + "§a! Награда: $150 + шашка + аптечка."));
                    syncZones(level.getServer());
                    event.setCanceled(true);
                }
                return;
            }
        }
    }

    private void giveSirenReward(ServerPlayer player) {
        Item ruble50 = BuiltInRegistries.ITEM.getOptional(RUBLE_50_ID).orElse(null);
        if (ruble50 != null) {
            giveOrDrop(player, new ItemStack(ruble50, 3));
        }
        giveOrDrop(player, new ItemStack(ModItems.FLARE_RED.get(), 1));
        Item medkit = BuiltInRegistries.ITEM.getOptional(FIRST_AID_ID).orElse(null);
        if (medkit != null) {
            giveOrDrop(player, new ItemStack(medkit, 1));
        }
    }

    private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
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
                case CONVOY -> "§6[104.2 FM] §f...стрельба и радиоперехват: укреплённый конвой в районе X≈"
                        + approxX + ", Z≈" + approxZ + " (§e" + config.warningSeconds() + " сек§f).";
                case SOS -> "§6[104.2 FM] §f...SOS... мед. лагерь в секторе X≈"
                        + approxX + ", Z≈" + approxZ + " (§e" + config.warningSeconds() + " сек§f).";
                case WAVE -> "§6[104.2 FM] §f...внимание! Зафиксирован сигнал сирены в районе X≈"
                        + approxX + ", Z≈" + approxZ + " (§e" + config.warningSeconds() + " сек§f).";
            };
            broadcast(server, Component.literal(msg));
        }
        syncZones(server);
        return ev;
    }

    private void activateEvent(ServerLevel city, EventData.ActiveEvent ev, long now) {
        ev.phase = EventData.Phase.ACTIVE;
        ev.expireGameTime = now + config.cleanupMinutes() * 1200L;
        if (!city.hasChunkAt(ev.pos)) {
            city.getChunk(ev.pos);
        }

        switch (ev.type) {
            case AIRDROP -> {
                ev.landed = false;
                double startY = ev.pos.getY() + 75.0; // HIGHER & SLOWER!
                droppingY.put(ev.id, startY);
                spawnDropVisuals(city, ev, startY);
                broadcast(city.getServer(), Component.literal(
                        "§6[104.2 FM] §eАирдроп #" + ev.id
                                + " сброшен на парашюте у §fX≈" + ev.approxX + ", Z≈" + ev.approxZ + "§e!"));
                updateEventBossBar(city, ev, now);
            }
            case CONVOY -> {
                // Fortified military convoy: NO zombies, 5 SWAT guards, 2 crates + barricades!
                placeEventCrate(city, ev.pos, ModBlocks.CONVOY_CRATE.get().defaultBlockState(),
                        MILITARY_LOOT, "§eКонтейнер конвоя #" + ev.id);
                BlockPos medPos = findAirOnlyAdjacent(city, ev.pos, 2, 0);
                if (medPos != null) {
                    placeEventCrate(city, medPos, ModBlocks.MEDICAL_CRATE.get().defaultBlockState(),
                            MEDICAL_LOOT, "§eПолевая аптечка конвоя #" + ev.id);
                    ev.debris.add(medPos);
                }
                placeAirOnlyProp(city, ev, ev.pos.offset(-2, 0, 0),
                        Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true));
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, 2), Blocks.COBBLESTONE_WALL.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(1, 0, 2), Blocks.IRON_BARS.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(-1, 0, -2), Blocks.IRON_BARS.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, -2), Blocks.COBBLESTONE_WALL.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(2, 0, 1), Blocks.REDSTONE_TORCH.defaultBlockState());
                spawnSoldiers(city, ev.pos, 5, ev.id);
                city.playSound(null, ev.pos, SoundEvents.IRON_GOLEM_HURT, SoundSource.HOSTILE, 1.6f, 0.6f);
                broadcast(city.getServer(), Component.literal(
                        "§6[104.2 FM] §bУкреплённый конвой #" + ev.id
                                + " (5 бойцов, 2 ящика) у §fX≈" + ev.approxX + ", Z≈" + ev.approxZ + "§b."));
                updateEventBossBar(city, ev, now);
            }
            case SOS -> {
                // Full medical distress camp scene + 8 leashed zombies!
                placeEventCrate(city, ev.pos, ModBlocks.MEDICAL_CRATE.get().defaultBlockState(),
                        MEDICAL_LOOT, "§cМедицинский лагерь SOS #" + ev.id);
                placeAirOnlyProp(city, ev, ev.pos.offset(1, 0, 0), Blocks.REDSTONE_TORCH.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(-1, 0, 0), Blocks.LANTERN.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, 1), Blocks.RED_CARPET.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, 2), Blocks.RED_CARPET.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(2, 0, 1),
                        Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true));
                spawnWave(city, ev.pos, 8, true, false, 0, ev.id);
                city.playSound(null, ev.pos, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 2.0f, 0.55f);
                broadcast(city.getServer(), Component.literal(
                        "§6[104.2 FM] §cЛагерь SOS #" + ev.id
                                + " у §fX≈" + ev.approxX + ", Z≈" + ev.approxZ + "§c. Много заражённых!"));
                updateEventBossBar(city, ev, now);
            }
            case WAVE -> {
                ev.sirenDisabled = false;
                ev.wavesSpawned = 0;
                ev.lastWaveTick = now;
                city.setBlock(ev.pos, ModBlocks.SIREN_BOX.get().defaultBlockState()
                        .setValue(SirenBoxBlock.ACTIVE, true), 3);
                placeAirOnlyProp(city, ev, ev.pos.offset(1, 0, 1), Blocks.IRON_BARS.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(-1, 0, 1), Blocks.IRON_BARS.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(1, 0, -1), Blocks.REDSTONE_TORCH.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(-1, 0, -1), Blocks.REDSTONE_TORCH.defaultBlockState());
                spawnWave(city, ev.pos, 8, true, true, 2, ev.id);
                city.playSound(null, ev.pos, SoundEvents.RAID_HORN.get(), SoundSource.HOSTILE, 2.5f, 0.72f);
                broadcast(city.getServer(), Component.literal(
                        "§6[104.2 FM] §cСирена #" + ev.id + " сработала у §fX≈"
                                + ev.approxX + ", Z≈" + ev.approxZ
                                + "§c — отключи рубильник ради награды!"));
                updateEventBossBar(city, ev, now);
            }
        }
    }

    private void landAirdrop(ServerLevel city, EventData.ActiveEvent ev, long now) {
        discardDropVisuals(city, ev.id);
        ev.landed = true;
        ev.unlockGameTime = now + config.airdropUnlockSeconds() * 20L;
        ev.unlockAnnounced = config.airdropUnlockSeconds() <= 0;
        placeAirdropCrate(city, ev.pos, RARE_LOOT, "§6Аирдроп #" + ev.id, !ev.unlockAnnounced);
        // Stronger leashed guard squad (8 mobs incl. 2 highlighted ELITE zombies!)
        spawnWave(city, ev.pos, 8, true, true, 2, ev.id);
        city.playSound(null, ev.pos, SoundEvents.GENERIC_EXPLODE, SoundSource.WEATHER, 2.0f, 0.65f);
        city.sendParticles(ParticleTypes.EXPLOSION_EMITTER,
                ev.pos.getX() + 0.5, ev.pos.getY() + 0.5, ev.pos.getZ() + 0.5,
                1, 0, 0, 0, 0);
        broadcast(city.getServer(), Component.literal(
                "§6[104.2 FM] §aАирдроп #" + ev.id
                        + " приземлился у §fX≈" + ev.approxX + ", Z≈" + ev.approxZ
                        + "§a. Разблокировка: §e" + config.airdropUnlockSeconds() + " сек§a."));
        updateEventBossBar(city, ev, now);
    }

    private BlockPos findAirOnlyAdjacent(ServerLevel city, BlockPos origin, int dx, int dz) {
        int x = origin.getX() + dx;
        int z = origin.getZ() + dz;
        int y = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos pos = new BlockPos(x, y, z);
        if (Math.abs(y - origin.getY()) <= 3
                && city.getBlockState(pos).isAir()
                && city.getBlockState(pos.below()).isSolid()) {
            return pos;
        }
        return null;
    }

    private void placeAirOnlyProp(ServerLevel city, EventData.ActiveEvent ev, BlockPos rawPos, BlockState state) {
        int y = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, rawPos.getX(), rawPos.getZ());
        BlockPos pos = new BlockPos(rawPos.getX(), y, rawPos.getZ());
        if (Math.abs(y - ev.pos.getY()) > 3) {
            return;
        }
        if (city.getBlockState(pos).isAir() && city.getBlockState(pos.below()).isSolid()) {
            city.setBlock(pos, state, 3);
            ev.debris.add(pos);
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

    private void placeEventCrate(ServerLevel city, BlockPos pos, BlockState state,
                                 ResourceLocation table, String customName) {
        city.setBlock(pos, state, 3);
        if (city.getBlockEntity(pos) instanceof EventCrateBlockEntity crate) {
            crate.setCustomName(Component.literal(customName));
            crate.setLootTable(table, random.nextLong());
            crate.setChanged();
        }
    }

    private List<SyncEventZonesPacket.Zone> buildZones(MinecraftServer server) {
        ServerLevel city = server.getLevel(CITY_KEY);
        long now = city == null ? 0L : city.getGameTime();
        List<SyncEventZonesPacket.Zone> list = new ArrayList<>();
        for (EventData.ActiveEvent ev : EventData.get(server).active()) {
            if (ev.type == EventType.WAVE && ev.sirenDisabled) {
                continue;
            }
            int cx = ev.phase == EventData.Phase.WARNING ? (ev.approxX >> 4) : (ev.pos.getX() >> 4);
            int cz = ev.phase == EventData.Phase.WARNING ? (ev.approxZ >> 4) : (ev.pos.getZ() >> 4);
            int radius = ev.phase == EventData.Phase.WARNING ? 2 : 1;
            int state;
            if (ev.phase == EventData.Phase.WARNING) {
                state = SyncEventZonesPacket.STATE_WARNING;
            } else if (ev.type == EventType.WAVE) {
                state = SyncEventZonesPacket.STATE_SIREN;
            } else if (ev.type == EventType.AIRDROP && (!ev.landed || now < ev.unlockGameTime)) {
                state = SyncEventZonesPacket.STATE_LOCKED;
            } else {
                state = SyncEventZonesPacket.STATE_UNLOCKED;
            }
            list.add(new SyncEventZonesPacket.Zone(
                    ev.id, ev.type.id(), ev.type.displayName() + " #" + ev.id,
                    cx, cz, radius, state));
        }
        // Include active market parcel drops so Xaero creates auto-waypoints & removes them on expiry!
        for (MarketDrop md : marketDrops) {
            list.add(new SyncEventZonesPacket.Zone(
                    md.fakeZoneId, "market", "Заказ: " + md.label,
                    md.target.getX() >> 4, md.target.getZ() >> 4, 0,
                    SyncEventZonesPacket.STATE_UNLOCKED));
        }
        return list;
    }

    private void syncZones(MinecraftServer server) {
        ModNetwork.sendZonesToAll(server, buildZones(server));
    }

    private void spawnSoldiers(ServerLevel city, BlockPos center, int count, int eventId) {
        EntityType<?> soldierType = BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.fromNamespaceAndPath("biomesoldiers", "swat_soldier")).orElse(EntityType.ZOMBIE);
        for (int i = 0; i < count; i++) {
            spawnMobNear(city, center, soldierType, 3, 8, false, false, eventId);
        }
    }

    private void spawnWave(ServerLevel city, BlockPos center, int count,
                           boolean includeRunners, boolean includeArmored, int eliteCount, int eventId) {
        EntityType<?> runnerType = includeRunners
                ? BuiltInRegistries.ENTITY_TYPE.getOptional(
                    ResourceLocation.fromNamespaceAndPath("zombies_plus", "runner_zombie")).orElse(EntityType.ZOMBIE)
                : EntityType.ZOMBIE;
        for (int i = 0; i < count; i++) {
            boolean elite = i < eliteCount;
            EntityType<?> type = elite ? EntityType.ZOMBIE
                    : ((includeRunners && i % 3 == 0) ? runnerType : EntityType.ZOMBIE);
            boolean armored = !elite && includeArmored && i < eliteCount + 2;
            spawnMobNear(city, center, type, 4, 11, armored, elite, eventId);
        }
    }

    private void spawnMobNear(ServerLevel city, BlockPos center, EntityType<?> type,
                              int minR, int maxR, boolean armored, boolean elite, int eventId) {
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
            if (entity instanceof Mob mob) {
                mob.finalizeSpawn(city, city.getCurrentDifficultyAt(spawnPos), MobSpawnType.EVENT, null, null);
                mob.setPersistenceRequired();
                mob.getPersistentData().putInt(GUARD_ID_TAG, eventId);
                mob.getPersistentData().putLong(GUARD_POS_TAG, center.asLong());
                if (elite && mob instanceof Zombie zmb) {
                    zmb.getPersistentData().putBoolean(ELITE_TAG, true);
                    zmb.setCustomName(Component.literal("§cЭлитный заражённый"));
                    zmb.setCustomNameVisible(true);
                    zmb.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));
                    zmb.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                    zmb.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
                    setBaseAttr(zmb.getAttribute(Attributes.MAX_HEALTH), 65.0);
                    setBaseAttr(zmb.getAttribute(Attributes.ATTACK_DAMAGE), 7.0);
                    setBaseAttr(zmb.getAttribute(Attributes.MOVEMENT_SPEED), 0.28);
                    setBaseAttr(zmb.getAttribute(Attributes.KNOCKBACK_RESISTANCE), 0.45);
                    zmb.setHealth(zmb.getMaxHealth());
                    zmb.addEffect(new MobEffectInstance(MobEffects.GLOWING, 24000, 0, false, false));
                    zmb.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 24000, 0, false, false));
                } else if (armored && mob instanceof Zombie zmb) {
                    zmb.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                    zmb.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.CHAINMAIL_CHESTPLATE));
                }
            }
            city.addFreshEntity(entity);
            return;
        }
    }

    private static void setBaseAttr(AttributeInstance attr, double val) {
        if (attr != null) {
            attr.setBaseValue(val);
        }
    }

    private BlockPos findNearSpot(ServerLevel city, BlockPos base, int minR, int maxR, boolean avoidSafe) {
        for (int attempt = 0; attempt < 20; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            int dist = minR + random.nextInt(Math.max(1, maxR - minR + 1));
            int x = Math.max(config.cityMinX(), Math.min(config.cityMaxX(),
                    base.getX() + (int) Math.round(Math.cos(angle) * dist)));
            int z = Math.max(config.cityMinZ(), Math.min(config.cityMaxZ(),
                    base.getZ() + (int) Math.round(Math.sin(angle) * dist)));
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
            if (avoidSafe && ZoneManager.tierAt(city.getServer(), x, z).isSafe()) {
                continue;
            }
            return pos;
        }
        return null;
    }

    private BlockPos findSafeSpot(ServerLevel city, ServerPlayer anchor) {
        BlockPos base = anchor != null && anchor.serverLevel() == city
                ? anchor.blockPosition() : new BlockPos(117, 81, 237);
        BlockPos found = findNearSpot(city, base, config.nearPlayerMinBlocks(), config.nearPlayerMaxBlocks(), true);
        if (found == null) {
            LogUtils.getLogger().warn("Could not find a safe event spot near {}, {} in zombieworld:city",
                    base.getX(), base.getZ());
        }
        return found;
    }

    public void spawnMarketDrop(ServerLevel city, ServerPlayer player, List<ItemStack> cargo, String label) {
        BlockPos base = player.blockPosition();
        BlockPos spot = base;
        for (int attempt = 0; attempt < 16; attempt++) {
            double ang = random.nextDouble() * Math.PI * 2.0;
            int dist = 10 + random.nextInt(11);
            int x = base.getX() + (int) Math.round(Math.cos(ang) * dist);
            int z = base.getZ() + (int) Math.round(Math.sin(ang) * dist);
            if (!city.hasChunkAt(new BlockPos(x, 64, z))) {
                continue;
            }
            int y = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos cand = new BlockPos(x, y, z);
            if (city.getBlockState(cand).isAir() && city.getBlockState(cand.below()).isSolid()) {
                spot = cand;
                break;
            }
        }
        double startY = spot.getY() + 30.0;
        MarketDrop md = new MarketDrop(nextMarketZoneId++, spot, cargo, label, startY);
        double cx = spot.getX() + 0.5;
        double cz = spot.getZ() + 0.5;
        addDisplayPart(city, md.visualIds, cx, startY, cz,
                "zombieworld:airdrop_crate", Map.of("locked", "false"),
                -0.4f, 0.0f, -0.4f, 0.8f, 0.8f, 0.8f, 0.7f);
        addDisplayPart(city, md.visualIds, cx, startY, cz,
                "minecraft:white_wool", Map.of(),
                -0.95f, 1.85f, -0.95f, 1.9f, 0.25f, 1.9f, 0.0f);
        marketDrops.add(md);
        syncZones(city.getServer());
    }

    private void tickMarketDrops(MinecraftServer server) {
        if (marketDrops.isEmpty()) {
            return;
        }
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null) {
            marketDrops.clear();
            return;
        }
        long now = city.getGameTime();
        for (MarketDrop md : marketDrops) {
            if (md.landed) {
                continue;
            }
            md.y -= 0.5;
            double cx = md.target.getX() + 0.5;
            double cz = md.target.getZ() + 0.5;
            if (md.y <= md.target.getY() || !city.hasChunkAt(md.target)) {
                for (UUID uuid : md.visualIds) {
                    Entity e = city.getEntity(uuid);
                    if (e != null) {
                        e.discard();
                    }
                }
                md.visualIds.clear();
                md.landed = true;
                md.expireGameTime = now + MARKET_DROP_LIFETIME_TICKS;
                city.setBlock(md.target, ModBlocks.AIRDROP_CRATE.get().defaultBlockState()
                        .setValue(AirdropCrateBlock.LOCKED, false), 3);
                if (city.getBlockEntity(md.target) instanceof AirdropCrateBlockEntity crate) {
                    crate.setCustomName(Component.literal("§aЗаказ: " + md.label));
                    for (int i = 0; i < Math.min(crate.getContainerSize(), md.cargo.size()); i++) {
                        crate.setItem(i, md.cargo.get(i).copy());
                    }
                    crate.setChanged();
                }
                city.playSound(null, md.target, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.0f, 1.2f);
                city.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, cx, md.target.getY() + 0.8, cz, 8, 0.2, 0.5, 0.2, 0.02);
                broadcast(server, Component.literal("§a[104.2 FM] §fПосылка «" + md.label + "» приземлилась у §f"
                        + md.target.getX() + " " + md.target.getY() + " " + md.target.getZ()
                        + " §7(автоудаление через 3 мин)."));
            } else {
                for (UUID uuid : md.visualIds) {
                    Entity e = city.getEntity(uuid);
                    if (e != null) {
                        e.setPos(cx, md.y, cz);
                    }
                }
                if (((int) Math.round(md.y * 2)) % 3 == 0) {
                    city.sendParticles(ParticleTypes.CLOUD, cx, md.y + 1.9, cz, 3, 0.5, 0.1, 0.5, 0.01);
                }
            }
        }
    }

    private static void broadcast(MinecraftServer server, Component msg) {
        PdaManager.recordRadio(msg.getString());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(msg);
        }
        server.sendSystemMessage(msg);
    }
}
