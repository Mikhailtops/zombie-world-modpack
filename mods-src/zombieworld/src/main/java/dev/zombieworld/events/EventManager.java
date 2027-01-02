package dev.zombieworld.events;

import com.mojang.logging.LogUtils;
import dev.zombieworld.blocks.AirdropCrateBlock;
import dev.zombieworld.blocks.AirdropCrateBlockEntity;
import dev.zombieworld.blocks.EventCrateBlockEntity;
import dev.zombieworld.blocks.ModBlocks;
import dev.zombieworld.blocks.SirenBoxBlock;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.Skills;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.loot.ClaimProtection;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncEventZonesPacket;
import dev.zombieworld.pda.PdaManager;
import dev.zombieworld.patrols.EasyNpcSpawner;
import dev.zombieworld.patrols.PatrolManager;
import dev.zombieworld.zones.ZoneManager;
import dev.zombieworld.zones.ZoneTier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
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
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.joml.Vector3f;

public final class EventManager {
    public static final ResourceLocation CITY_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "city");
    private static final ResourceKey<Level> CITY_KEY = ResourceKey.create(Registries.DIMENSION, CITY_ID);
    private static final ResourceLocation COMMON_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_common");
    private static final ResourceLocation RARE_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_rare");
    private static final ResourceLocation MILITARY_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_military");
    private static final ResourceLocation MEDICAL_LOOT = ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/city_medical");
    private static final ResourceLocation RUBLE_50_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_50");
    private static final ResourceLocation RUBLE_10_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_10");
    private static final ResourceLocation FIRST_AID_ID = ResourceLocation.fromNamespaceAndPath("marbledsfirstaid", "first_aid_kit");

    private static final double GUARD_LEASH_BLOCKS = 18.0;
    private static final double CONVOY_AGGRO_RANGE = 26.0;
    private static final long WAVE_INTERVAL_TICKS = 360L;
    private static final long HORDE_LIFETIME_TICKS = 160 * 20L;
    private static final String HORDE_GUARD = "zw_horde_guard";
    private static final long MARKET_DROP_LIFETIME_TICKS = 2400L; // 2 min max (or 5s after emptied!)
    private static final long EMPTY_EVENT_GRACE_TICKS = 300L; // 15s after emptied
    private static final long EMPTY_MARKET_GRACE_TICKS = 100L; // 5s after emptied
    private static final int BORDER_WARN_MARGIN = 64;
    private static final String AIRDROP_VISUAL_TAG = "zombieworld_airdrop_visual";
    private static final String GUARD_ID_TAG = "zw_guard_id";
    private static final String GUARD_POS_TAG = "zw_guard_pos";
    private static final String CONVOY_HOSTILE_TAG = "zw_convoy_hostile";
    private static final String ELITE_TAG = "zw_elite";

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
        final ServerLevel level;
        final BlockPos target;
        final List<ItemStack> cargo;
        final String label;
        double y;
        boolean landed;
        boolean cratePlaced;
        long expireGameTime;
        final List<UUID> visualIds = new ArrayList<>();

        MarketDrop(int fakeZoneId, ServerLevel level, BlockPos target, List<ItemStack> cargo, String label, double startY) {
            this.fakeZoneId = fakeZoneId;
            this.level = level;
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
    private final Map<Integer, Double> droppingY = new HashMap<>();
    private final Map<Integer, List<UUID>> dropVisuals = new HashMap<>();
    private final Map<UUID, Long> borderWarnCooldown = new HashMap<>();
    private final List<ActiveFlare> activeFlares = new ArrayList<>();
    private final List<MarketDrop> marketDrops = new ArrayList<>();
    private EventConfig config = EventConfig.DEFAULT;
    private ClaimProtection claims;
    private int tickCounter = 0;
    private int sweepCounter = 0;
    private int nextMarketZoneId = 90000;
    private long nextHordeAttempt;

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
        MinecraftServer server = event.getServer();
        hideLegacyZombieKillsSidebar(server);
        scheduleNextIfUnset(server);
        for (ServerLevel level : server.getAllLevels()) {
            sweepOrphanedVisuals(level);
            flushPendingCleanup(level);
        }
        syncZones(server);
    }

    public void serverStopping(ServerStoppingEvent event) {
        MinecraftServer server = event.getServer();
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city != null) {
            for (int id : List.copyOf(dropVisuals.keySet())) {
                discardDropVisuals(city, id);
            }
        }
        for (MarketDrop md : marketDrops) {
            for (UUID uuid : md.visualIds) {
                Entity e = md.level.getEntity(uuid);
                if (e != null) {
                    e.discard();
                }
            }
            if (!md.landed) {
                placeMarketCrate(md.level, md);
            }
            if (md.cratePlaced) {
                EventData.marketCleanup(md.level).queueCleanup(md.target);
            }
        }
        droppingY.clear();
        dropVisuals.clear();
        marketDrops.clear();
        borderWarnCooldown.clear();
        activeFlares.clear();
        nextHordeAttempt = 0;
        claims = null;
    }

    private static void hideLegacyZombieKillsSidebar(MinecraftServer server) {
        var sb = server.getScoreboard();
        var obj = sb.getDisplayObjective(1);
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

    public void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            hideLegacyZombieKillsSidebar(player.server);
            syncZonesToPlayer(player);
        }
    }

    public void playerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncZonesToPlayer(player);
        }
    }

    private void syncZonesToPlayer(ServerPlayer player) {
        if (player.serverLevel().dimension().location().equals(CITY_ID)) {
            ModNetwork.sendZonesToPlayer(player, buildZones(player.server));
        } else {
            ModNetwork.sendZonesToPlayer(player, List.of());
        }
    }

    public void reloadConfig() {
        config = EventConfig.load();
    }

    public EventConfig config() {
        return config;
    }

    public boolean insideCity(int x, int z) {
        return x >= config.cityMinX() && x <= config.cityMaxX() && z >= config.cityMinZ() && z <= config.cityMaxZ();
    }

    public void onEventsStopped(MinecraftServer server, List<EventData.ActiveEvent> stopped) {
        ServerLevel city = server.getLevel(CITY_KEY);
        EventData data = EventData.get(server);
        if (city != null) {
            for (EventData.ActiveEvent ev : stopped) {
                discardDropVisuals(city, ev.id);
                cleanupEventWorld(city, data, ev);
            }
        }
        var aliveIds = data.active().stream().map(e -> e.id).toList();
        droppingY.keySet().removeIf(id -> !aliveIds.contains(id));
        syncZones(server);
    }

    public boolean useGreenFlare(ServerLevel level, ServerPlayer player) {
        if (!level.dimension().location().equals(CITY_ID)) {
            player.displayClientMessage(Component.literal("§cЗелёную шашку можно использовать только в городе (zombieworld:city)."), true);
            return false;
        }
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
        EventClass eventClass = classAt(level, spot);
        int delay = eventClass.unlockDelayTicks(EventType.AIRDROP, random);
        long unlock = trigger + delay;
        long expire = trigger + config.cleanupMinutes() * 1200L;
        EventData data = EventData.get(level.getServer());
        EventData.ActiveEvent ev = new EventData.ActiveEvent(
                data.nextId(), EventType.AIRDROP, eventClass, delay, random.nextLong(), spot, spot.getX(), spot.getZ(),
                EventData.Phase.WARNING, trigger, unlock, expire);
        data.add(ev);
        activeFlares.add(new ActiveFlare(level.dimension(), player.blockPosition(), true, now + 240L));
        level.playSound(null, player.blockPosition(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 1.4f, 0.7f);
        radio(level.getServer(), ev, " — сигнал шашки принят, сброс через 25 сек ("
                + spot.getX() + " " + spot.getY() + " " + spot.getZ() + ").");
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
        boolean zonesChanged = expireMarketDrops();

        // Pending cleanups and parcel visuals are local to their dimensions.
        sweepCounter++;
        if (sweepCounter % 5 == 0) {
            server.getAllLevels().forEach(this::flushPendingCleanup);
        }
        if (sweepCounter % 60 == 0) {
            server.getAllLevels().forEach(this::sweepOrphanedVisuals);
        }

        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null) {
            return;
        }
        enforceCityBorder(city);
        long now = city.getGameTime();
        EventData data = EventData.get(server);
        List<EventData.ActiveEvent> toRemove = new ArrayList<>();
        for (EventData.ActiveEvent ev : List.copyOf(data.active())) {
            if (ev.phase == EventData.Phase.WARNING) {
                if (now >= ev.triggerGameTime) {
                    if (!activateEvent(city, ev, now)) {
                        toRemove.add(ev);
                        radio(server, ev, " — подходящего места для события нет.");
                    }
                    data.markDirty();
                    zonesChanged = true;
                }
                continue;
            }

            if (ev.type == EventType.HORDE) {
                if (tickHorde(city, ev, data, now)) {
                    toRemove.add(ev);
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
                if (now % 40L == 0L || ev.blackDawnAirdrop) {
                    manageGuards(city, ev);
                }
                if (ev.skirmish != null) {
                    ev.skirmish.target(city);
                }
                // Shorten remaining lifetime to 15s once crate has been opened & fully looted!
                if (ev.type != EventType.WAVE && ev.unlockAnnounced
                        && (ev.skirmish == null || ev.skirmish.resolved())
                        && isCrateEmpty(city, ev.pos)
                        && ev.expireGameTime - now > EMPTY_EVENT_GRACE_TICKS) {
                    ev.expireGameTime = now + EMPTY_EVENT_GRACE_TICKS;
                    data.markDirty();
                }
                if (ev.landed && now >= ev.unlockGameTime) {
                    zonesChanged |= unlockEvent(city, ev, data);
                }
                if (ev.landed && ev.wavesSpawned < ev.totalWaves() && now - ev.lastWaveTick >= WAVE_INTERVAL_TICKS) {
                    spawnNextGroup(city, ev, now);
                    data.markDirty();
                }
                if (ev.type == EventType.SOS && (now / 20L) % 6L == 0L) {
                    city.playSound(null, ev.pos, SoundEvents.NOTE_BLOCK_PLING.get(), SoundSource.BLOCKS, 1.4f, 0.65f);
                }
                if (ev.type == EventType.WAVE && !ev.sirenDisabled) {
                    if ((now / 20L) % 8L == 0L) {
                        city.playSound(null, ev.pos, SoundEvents.RAID_HORN.get(), SoundSource.HOSTILE, 2.0f, 0.72f);
                    }
                }
            }

            if (now >= ev.expireGameTime) {
                toRemove.add(ev);
                cleanupEventWorld(city, data, ev);
                droppingY.remove(ev.id);
                radio(server, ev, " — сигнал угас.");
                zonesChanged = true;
            }
        }
        for (EventData.ActiveEvent rem : toRemove) {
            data.remove(rem);
        }

        // Sync HUD cards every second when any event or market parcel exists (or immediately on change)
        if (zonesChanged || !data.active().isEmpty() || !marketDrops.isEmpty()) {
            syncZones(server);
        }

        if (config.enabled() && data.isAutoEnabled()) {
            scheduleHorde(city, data, now);
        }
        if (config.enabled() && data.isAutoEnabled() && data.active().isEmpty()) {
            if (data.nextAutoGameTime() <= 0) {
                data.setNextAutoGameTime(now + randomCooldownTicks());
            } else if (now >= data.nextAutoGameTime()) {
                List<ServerPlayer> cityPlayers = city.players();
                if (server.getPlayerCount() >= config.minOnlinePlayers() && !cityPlayers.isEmpty()) {
                    ServerPlayer anchor = cityPlayers.get(random.nextInt(cityPlayers.size()));
                    EventType[] pool = skirmishesAvailable()
                            ? new EventType[]{EventType.AIRDROP, EventType.CONVOY, EventType.SOS, EventType.WAVE, EventType.SKIRMISH}
                            : new EventType[]{EventType.AIRDROP, EventType.CONVOY, EventType.SOS, EventType.WAVE};
                    EventType chosen = pool[random.nextInt(pool.length)];
                    startEvent(server, chosen, anchor, false, false, null);
                }
                data.setNextAutoGameTime(now + randomCooldownTicks());
            }
        }
    }

    private void scheduleHorde(ServerLevel city, EventData data, long now) {
        if (data.nextHordeGameTime() == 0) {
            data.setNextHordeGameTime(now + hordeInterval());
        } else if (now >= data.nextHordeGameTime() && now >= nextHordeAttempt
                && data.active().stream().noneMatch(e -> e.type == EventType.HORDE)) {
            var players = city.players().stream().filter(EventManager::hordePlayer).toList();
            if (!players.isEmpty()) {
                nextHordeAttempt = now + 200;
                if (startEvent(city.getServer(), EventType.HORDE, players.get(random.nextInt(players.size())), false, false, null) != null) {
                    data.setNextHordeGameTime(now + hordeInterval());
                }
            }
        }
    }

    private long hordeInterval() {
        return 4L * 24000 + random.nextInt(24001);
    }

    private static boolean hordePlayer(ServerPlayer player) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator()
                && !ZoneManager.isSafe(player.serverLevel(), player.blockPosition());
    }

    private boolean tickHorde(ServerLevel city, EventData.ActiveEvent ev, EventData data, long now) {
        if (city.hasChunkAt(ev.pos) && ev.wavesSpawned < ev.totalWaves() && now - ev.lastWaveTick >= WAVE_INTERVAL_TICKS) {
            spawnNextGroup(city, ev, now);
            data.markDirty();
        }
        boolean cleared = ev.wavesSpawned == ev.totalWaves() && ev.guards.isEmpty();
        if (!cleared && now < ev.expireGameTime) {
            return false;
        }
        int payout = 90 + 45 * ev.eventClass.ordinal();
        if (!cleared) {
            payout /= 2;
        }
        if (ev.wavesSpawned == ev.totalWaves()) {
            for (ServerPlayer player : city.players()) {
                if (hordePlayer(player) && player.blockPosition().distSqr(ev.pos) <= 64 * 64
                        && ev.hordePlayers.getOrDefault(player.getUUID(), -1) >= 0) {
                    WalletItem.creditPlayer(player, payout);
                    var reputation = FactionData.get(city.getServer());
                    int bonus = cleared ? 3 : 2;
                    reputation.addScore(player.getStringUUID(), Faction.OPLOT, bonus);
                    reputation.addScore(player.getStringUUID(), Faction.KORDON, bonus);
                    player.sendSystemMessage(Component.literal("§a[Кровавая волна] +$" + payout
                            + " и +" + bonus + " репутации Оплоту и Кордону."));
                    Skills.award(player, SkillBranch.ASSAULT, 40);
                    if (ev.hordePlayers.get(player.getUUID()) > 0) {
                        scoutEvent(player, ev.pos);
                    }
                }
            }
        }
        cleanupEventWorld(city, data, ev);
        radio(city.getServer(), ev, cleared ? " — район зачищен." : " — орда рассеялась.");
        return true;
    }

    static void scoutEvent(ServerPlayer player, BlockPos pos) {
        var tier = ZoneManager.tierAt(player.server, pos.getX(), pos.getZ());
        if (tier == dev.zombieworld.zones.ZoneTier.T2 || tier == dev.zombieworld.zones.ZoneTier.T3) {
            Skills.award(player, SkillBranch.SCOUT, 25);
        }
    }

    public static void lootedAirdrop(ServerPlayer player, BlockPos position) {
        if (!Skills.playable(player) || !player.serverLevel().dimension().equals(CITY_KEY)) {
            return;
        }
        EventData data = EventData.get(player.server);
        for (var event : data.active()) {
            if (event.type == EventType.AIRDROP && event.unlockAnnounced && event.pos.equals(position)) {
                if (event.lootedBy.add(player.getUUID())) {
                    data.markDirty();
                    Skills.award(player, SkillBranch.ASSAULT, 40);
                    Skills.award(player, SkillBranch.ENGINEER, 45);
                    scoutEvent(player, position);
                }
                return;
            }
        }
    }

    private void sweepOrphanedVisuals(ServerLevel city) {
        Set<UUID> alive = new HashSet<>();
        for (List<UUID> list : dropVisuals.values()) {
            alive.addAll(list);
        }
        for (MarketDrop md : marketDrops) {
            alive.addAll(md.visualIds);
        }
        for (ServerPlayer p : city.players()) {
            AABB box = new AABB(p.blockPosition()).inflate(200.0, 140.0, 200.0);
            List<Display.BlockDisplay> found = city.getEntitiesOfClass(Display.BlockDisplay.class, box,
                    e -> e.getTags().contains(AIRDROP_VISUAL_TAG) && !alive.contains(e.getUUID()));
            for (Display.BlockDisplay e : found) {
                e.discard();
            }
        }
    }

    private void flushPendingCleanup(ServerLevel city) {
        EventData data = EventData.marketCleanup(city);
        if (data.pendingCleanup().isEmpty()) {
            return;
        }
        List<BlockPos> done = new ArrayList<>();
        for (BlockPos pos : data.pendingCleanup()) {
            if (city.hasChunkAt(pos)) {
                clearAndRemoveBlock(city, pos);
                done.add(pos);
            }
        }
        if (!done.isEmpty()) {
            data.pendingCleanup().removeAll(done);
            data.setDirty();
        }
    }

    private void removeOrQueue(ServerLevel city, EventData data, BlockPos pos) {
        if (city.hasChunkAt(pos)) {
            clearAndRemoveBlock(city, pos);
        } else {
            data.queueCleanup(pos);
        }
    }

    private boolean isCrateEmpty(ServerLevel city, BlockPos pos) {
        BlockEntity be = city.getBlockEntity(pos);
        if (!(be instanceof Container c)) {
            return false;
        }
        // NEVER treat an unopened container with a pending LootTable as empty!
        String table = be.saveWithoutMetadata().getString("LootTable");
        if (!table.isEmpty()) {
            return false;
        }
        return c.isEmpty();
    }

    private void manageGuards(ServerLevel city, EventData.ActiveEvent ev) {
        AABB box = new AABB(ev.pos).inflate(48.0, 20.0, 48.0);
        List<Mob> guards = city.getEntitiesOfClass(Mob.class, box,
                m -> m.isAlive() && m.getPersistentData().getInt(GUARD_ID_TAG) == ev.id);
        double maxDistSq = GUARD_LEASH_BLOCKS * GUARD_LEASH_BLOCKS;
        for (Mob guard : guards) {
            // Make convoy SWAT guards actively hostile to nearby survival/adventure players!
            if ((guard.getPersistentData().getBoolean(CONVOY_HOSTILE_TAG)
                    || ev.blackDawnAirdrop && guard.getTags().contains(EasyNpcSpawner.GUARD_ID))
                    && (guard.getTarget() == null || !guard.getTarget().isAlive())) {
                ServerPlayer nearest = findNearestTargetablePlayer(city, guard, CONVOY_AGGRO_RANGE);
                if (nearest != null) {
                    guard.setTarget(nearest);
                }
            }
            double distSq = guard.blockPosition().distSqr(ev.pos);
            if (distSq > maxDistSq && (guard.getTarget() == null
                    || guard.getTarget().blockPosition().distSqr(ev.pos) > maxDistSq * 1.4)) {
                guard.getNavigation().moveTo(ev.pos.getX() + 0.5, ev.pos.getY(), ev.pos.getZ() + 0.5, 1.15);
            }
        }
    }

    private ServerPlayer findNearestTargetablePlayer(ServerLevel city, Mob mob, double range) {
        double bestSq = range * range;
        ServerPlayer best = null;
        for (ServerPlayer p : city.players()) {
            if (!p.isAlive() || p.isCreative() || p.isSpectator()) {
                continue;
            }
            double d = p.distanceToSqr(mob);
            if (d <= bestSq) {
                bestSq = d;
                best = p;
            }
        }
        return best;
    }

    private void discardEventGuards(ServerLevel city, EventData.ActiveEvent ev) {
        if (ev.type == EventType.HORDE) {
            for (UUID id : List.copyOf(ev.guards)) {
                Entity guard = city.getEntity(id);
                if (guard != null) {
                    guard.discard();
                }
            }
            return;
        }
        var presetGuards = new ArrayList<Entity>();
        for (Entity entity : city.getAllEntities()) {
            if (entity.getTags().contains(EasyNpcSpawner.GUARD_ID)
                    && entity.getPersistentData().getInt(EasyNpcSpawner.GUARD_ID) == ev.id) {
                presetGuards.add(entity);
            }
        }
        presetGuards.forEach(Entity::discard);
        if (!city.hasChunkAt(ev.pos)) {
            return;
        }
        AABB box = new AABB(ev.pos).inflate(64.0, 28.0, 64.0);
        List<Mob> guards = city.getEntitiesOfClass(Mob.class, box,
                m -> m.isAlive() && m.getPersistentData().getInt(GUARD_ID_TAG) == ev.id);
        for (Mob guard : guards) {
            guard.discard();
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
        addDisplayPart(city, ids, cx, y, cz,
                "zombieworld:airdrop_crate", Map.of("locked", "true"),
                -0.5f, 0.0f, -0.5f, 1.0f, 1.0f, 1.0f, 1.2f);
        addDisplayPart(city, ids, cx, y, cz,
                "minecraft:white_wool", Map.of(),
                -2.2f, 3.65f, -2.2f, 4.4f, 0.45f, 4.4f, 0.0f);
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
            case HORDE, SKIRMISH -> city.sendParticles(AMBER_SPARK,
                    ev.pos.getX() + 0.5, ev.pos.getY() + 1.2, ev.pos.getZ() + 0.5,
                    3, 0.2, 0.35, 0.2, 0.01);
        }
    }

    private boolean unlockEvent(ServerLevel city, EventData.ActiveEvent ev, EventData data) {
        if (hasPendingGuards(city, ev, data)) {
            return false;
        }
        boolean announced = !ev.unlockAnnounced;
        if (announced) {
            var blockEntity = city.getBlockEntity(ev.pos);
            if (blockEntity instanceof AirdropCrateBlockEntity crate) {
                var state = city.getBlockState(ev.pos);
                if (state.getValue(AirdropCrateBlock.LOCKED)) {
                    fillPrize(city, ev, crate);
                    city.setBlock(ev.pos, state.setValue(AirdropCrateBlock.LOCKED, false), 3);
                }
            } else if (blockEntity instanceof EventCrateBlockEntity crate && crate.isEventLocked()) {
                fillPrize(city, ev, crate);
                crate.setEventLocked(false);
            }
            ev.unlockAnnounced = true;
            data.markDirty();
            radio(city.getServer(), ev, " — " + (ev.type == EventType.WAVE ? "сирену можно отключить" : "груз открыт")
                    + ". Координаты: " + ev.pos.toShortString() + ".");
            city.playSound(null, ev.pos, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.5f, 0.9f);
        }
        if (ev.type == EventType.CONVOY) {
            for (BlockPos extra : ev.debris) {
                if (city.hasChunkAt(extra) && city.getBlockEntity(extra) instanceof EventCrateBlockEntity crate
                        && crate.isEventLocked()) {
                    EventRewards.fill(city, extra, crate, MEDICAL_LOOT, List.of(), ev.guardSeed ^ extra.asLong());
                    crate.setEventLocked(false);
                }
            }
        }
        return announced;
    }

    private static boolean hasPendingGuards(ServerLevel city, EventData.ActiveEvent ev, EventData data) {
        if (!ev.guardLocked()) {
            return false;
        }
        if (ev.needsGuardScan) {
            for (Mob npc : city.getEntitiesOfClass(Mob.class, new AABB(ev.pos).inflate(64, 48, 64),
                    mob -> mob.isAlive() && mob.getPersistentData().getInt(GUARD_ID_TAG) == ev.id)) {
                ev.guards.add(npc.getUUID());
            }
            ev.needsGuardScan = false;
            data.markDirty();
        }
        return ev.guardsRemaining() > 0 || ev.wavesSpawned < ev.totalWaves();
    }

    public void onGuardJoin(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() && event.getLevel() instanceof ServerLevel city
                && event.getEntity() instanceof Mob mob && mob.isAlive()) {
            if (mob.getTags().contains(HORDE_GUARD) && EventData.get(city.getServer()).active().stream()
                    .noneMatch(ev -> ev.type == EventType.HORDE && ev.id == mob.getPersistentData().getInt(GUARD_ID_TAG))) {
                event.setCanceled(true);
                return;
            }
            updateLoadedGuard(city, mob, true);
        }
    }

    public void onGuardLeave(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel city && event.getEntity() instanceof Mob mob
                && mob.getRemovalReason() != null && (mob.getRemovalReason().shouldDestroy()
                || mob.getRemovalReason() == Entity.RemovalReason.CHANGED_DIMENSION)) {
            updateLoadedGuard(city, mob, false);
        }
    }

    public void onGuardDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof Mob mob && mob.level() instanceof ServerLevel city) {
            if (mob.getTags().contains(HORDE_GUARD) && event.getSource().getEntity() instanceof ServerPlayer player
                    && player.serverLevel() == city && hordePlayer(player)) {
                EventData data = EventData.get(city.getServer());
                int id = mob.getPersistentData().getInt(GUARD_ID_TAG);
                for (var horde : data.active()) {
                    if (horde.type == EventType.HORDE && horde.id == id && horde.guards.contains(mob.getUUID())) {
                        horde.hordePlayers.merge(player.getUUID(), 1, (kills, next) -> kills < 0 ? kills : kills + next);
                        data.markDirty();
                        break;
                    }
                }
            }
            updateLoadedGuard(city, mob, false);
        } else if (event.getEntity() instanceof ServerPlayer player) {
            EventData data = EventData.get(player.server);
            for (var horde : data.active()) {
                if (horde.type == EventType.HORDE && horde.hordePlayers.replace(player.getUUID(), -1) != null) {
                    data.markDirty();
                }
            }
        }
    }

    private static void updateLoadedGuard(ServerLevel city, Mob mob, boolean added) {
        int id = mob.getPersistentData().getInt(GUARD_ID_TAG);
        if (id <= 0 || !city.dimension().equals(CITY_KEY)) {
            return;
        }
        EventData data = EventData.get(city.getServer());
        for (var event : data.active()) {
            if (event.id == id && (event.guardLocked() || event.type == EventType.HORDE)) {
                if (added ? event.guards.add(mob.getUUID()) : event.guards.remove(mob.getUUID())) {
                    data.markDirty();
                }
                return;
            }
        }
    }

    private static void fillPrize(ServerLevel city, EventData.ActiveEvent ev,
                                  RandomizableContainerBlockEntity crate) {
        ResourceLocation pool = ev.eventClass == EventClass.C1 ? COMMON_LOOT : switch (ev.type) {
            case AIRDROP -> ev.eventClass == EventClass.C2 ? MILITARY_LOOT : RARE_LOOT;
            case CONVOY -> MILITARY_LOOT;
            case SOS -> MEDICAL_LOOT;
            case WAVE, SKIRMISH, HORDE -> COMMON_LOOT;
        };
        var extras = ev.type == EventType.SKIRMISH ? List.<ItemStack>of() : EventRewards.roll(ev).stacks();
        EventRewards.fill(city, ev.pos, crate, pool, extras, ev.guardSeed);
    }

    private void clearAndRemoveBlock(ServerLevel city, BlockPos pos) {
        BlockState st = city.getBlockState(pos);
        if (st.is(ModBlocks.AIRDROP_CRATE.get()) || st.is(ModBlocks.CONVOY_CRATE.get())
                || st.is(ModBlocks.MEDICAL_CRATE.get()) || st.is(ModBlocks.SIREN_BOX.get())
                || st.is(Blocks.CAMPFIRE) || st.is(Blocks.IRON_BARS)
                || st.is(Blocks.COBBLESTONE_WALL) || st.is(Blocks.RED_CARPET)
                || st.is(Blocks.REDSTONE_TORCH) || st.is(Blocks.LANTERN)) {
            if (city.getBlockEntity(pos) instanceof Container c) {
                c.clearContent();
            }
            city.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private void cleanupEventWorld(ServerLevel city, EventData data, EventData.ActiveEvent ev) {
        if (ev.type == EventType.HORDE) {
            discardEventGuards(city, ev);
            return;
        }
        removeOrQueue(city, data, ev.pos);
        for (BlockPos debrisPos : ev.debris) {
            removeOrQueue(city, data, debrisPos);
        }
        ev.debris.clear();
        discardEventGuards(city, ev);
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
            if (ev.phase != EventData.Phase.ACTIVE || !ev.landed) {
                continue;
            }
            BlockState state = level.getBlockState(pos);
            boolean primary = ev.pos.equals(pos) && switch (ev.type) {
                case AIRDROP -> state.is(ModBlocks.AIRDROP_CRATE.get());
                case CONVOY -> state.is(ModBlocks.CONVOY_CRATE.get());
                case SOS, SKIRMISH -> state.is(ModBlocks.MEDICAL_CRATE.get());
                case WAVE -> state.is(ModBlocks.SIREN_BOX.get());
                case HORDE -> false;
            };
            if (!primary && !(ev.type == EventType.CONVOY && ev.debris.contains(pos)
                    && state.is(ModBlocks.MEDICAL_CRATE.get()))) {
                continue;
            }
            if (hasPendingGuards(level, ev, data)) {
                String warning = ev.guardsRemaining() > 0 ? "Осталось охраны: " + ev.guardsRemaining() : "Подходит подкрепление";
                player.displayClientMessage(Component.literal(warning), true);
                event.setCanceled(true);
                return;
            }
            long leftTicks = ev.unlockGameTime - now;
            if (leftTicks > 0) {
                player.displayClientMessage(Component.literal("§c" + ev.label()
                        + " — доступ через §e" + (leftTicks + 19) / 20 + " сек."), true);
                event.setCanceled(true);
                return;
            }
            unlockEvent(level, ev, data);
            if (ev.type == EventType.WAVE && !ev.sirenDisabled) {
                if (state.getValue(SirenBoxBlock.ACTIVE)) {
                    ev.sirenDisabled = true;
                    level.playSound(null, pos, SoundEvents.BEACON_DEACTIVATE, SoundSource.BLOCKS, 1.8f, 0.85f);
                    level.playSound(null, pos, SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.2f, 1.1f);
                    level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING,
                            pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 25, 0.5, 0.7, 0.5, 0.25);
                    EventRewards reward = EventRewards.roll(ev);
                    giveSirenReward(player, reward);
                    cleanupEventWorld(level, data, ev);
                    data.remove(ev);
                    radio(level.getServer(), ev, " — отключена игроком " + player.getGameProfile().getName()
                            + ". Награда: $" + reward.dollars() + " и припасы.");
                    syncZones(level.getServer());
                    event.setCanceled(true);
                }
                return;
            }
        }
    }

    private void giveSirenReward(ServerPlayer player, EventRewards reward) {
        for (ItemStack stack : reward.stacks()) {
            giveOrDrop(player, stack);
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
                                            ServerPlayer anchor, boolean immediate, boolean exactHere,
                                            EventClass requestedClass) {
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null || exactHere && (anchor == null || anchor.serverLevel() != city)
                || type == EventType.SKIRMISH && !skirmishesAvailable()) {
            return null;
        }
        BlockPos target = exactHere ? anchor.blockPosition() : findSafeSpot(city, anchor);
        if (target == null || type == EventType.HORDE && (ZoneManager.isSafe(city, target)
                    || EventData.get(server).active().stream().anyMatch(e -> e.type == EventType.HORDE))
                || exactHere && (!city.getBlockState(target).isAir()
                || claims != null && claims.at(city, target) != ClaimProtection.State.UNCLAIMED)) {
            return null;
        }
        EventClass eventClass = requestedClass == null ? classAt(city, target) : requestedClass;
        int delay = eventClass.unlockDelayTicks(type, random);
        long now = city.getGameTime();
        int warnTicks = immediate ? 0 : config.warningSeconds() * 20;
        long trigger = now + warnTicks;
        long unlock = trigger + delay;
        long expire = trigger + config.cleanupMinutes() * 1200L;
        int approxX = target.getX() + random.nextInt(101) - 50;
        int approxZ = target.getZ() + random.nextInt(101) - 50;

        EventData data = EventData.get(server);
        EventData.ActiveEvent ev = new EventData.ActiveEvent(
                data.nextId(), type, eventClass, delay, random.nextLong(), target, approxX, approxZ,
                immediate ? EventData.Phase.ACTIVE : EventData.Phase.WARNING,
                trigger, unlock, expire);
        data.add(ev);

        if (immediate) {
            if (!activateEvent(city, ev, now)) {
                data.remove(ev);
                return null;
            }
            data.markDirty();
        } else {
            if (type == EventType.SOS) {
                dev.zombieworld.groups.Groups.interceptSos(server, ev.pos, config.warningSeconds());
            }
            String msg = switch (type) {
                case AIRDROP -> "транспортный борт над городом";
                case CONVOY -> "стрельба и радиоперехват";
                case SOS -> "сигнал медлагеря";
                case WAVE -> "зафиксирован сигнал сирены";
                case SKIRMISH -> "две фракции сходятся для боя";
                case HORDE -> "к району движется орда заражённых";
            };
            radio(server, ev, " — " + msg + " у X≈" + approxX + ", Z≈" + approxZ
                    + ". Через " + config.warningSeconds() + " сек.");
        }
        syncZones(server);
        return ev;
    }

    private EventClass classAt(ServerLevel city, BlockPos pos) {
        return EventClass.choose(ZoneManager.tierAt(city.getServer(), pos.getX(), pos.getZ()), random);
    }

    private static boolean skirmishesAvailable() {
        var patrols = PatrolManager.instance();
        return patrols != null && patrols.spawner() != null && patrols.spawner().available()
                && !patrols.config().tiers().isEmpty();
    }

    private boolean beginSkirmish(ServerLevel city, EventData.ActiveEvent ev) {
        var patrols = PatrolManager.instance();
        var origin = patrols.surface(city, ev.pos.getX(), ev.pos.getZ());
        if (origin == null || !origin.equals(ev.pos)) {
            return false;
        }
        ZoneTier zone = ZoneManager.tierAt(city.getServer(), origin.getX(), origin.getZ());
        var tier = patrols.config().tiers().get(zone);
        if (tier == null) {
            return false;
        }
        var composition = new Random(ev.guardSeed);
        int roll = composition.nextInt(100);
        Faction first = roll < (zone == ZoneTier.T1 ? 68 : 24) ? Faction.OPLOT : Faction.KORDON;
        Faction second = roll >= 92 ? Faction.STERVYATNIKI : Faction.BLACK_DAWN;
        int size = switch (ev.eventClass) {
            case C1 -> 2;
            case C2 -> 3;
            case C3, C4 -> 4;
        };
        var firstPresets = tier.members(first, size, composition);
        var secondPresets = tier.members(second, size, composition);
        for (int i = 0; i < 20; i++) {
            double angle = composition.nextDouble() * 2 * Math.PI;
            int halfDistance = composition.nextInt(9, 13);
            int dx = (int) Math.round(Math.cos(angle) * halfDistance);
            int dz = (int) Math.round(Math.sin(angle) * halfDistance);
            double separation = 2 * Math.hypot(dx, dz);
            if (separation < 18 || separation > 24) {
                continue;
            }
            BlockPos left = patrols.surface(city, origin.getX() + dx, origin.getZ() + dz);
            BlockPos right = patrols.surface(city, origin.getX() - dx, origin.getZ() - dz);
            if (left == null || right == null || Math.abs(left.getY() - origin.getY()) > 4
                    || Math.abs(right.getY() - origin.getY()) > 4) {
                continue;
            }
            var firstPositions = patrols.formation(city, left, size, 3);
            var secondPositions = patrols.formation(city, right, size, 3);
            if (firstPositions.size() != size || secondPositions.size() != size) {
                continue;
            }
            var a = patrols.spawnGroup(city, firstPresets, firstPositions, first, null, ev.id, true);
            if (a.isEmpty()) {
                return false;
            }
            var b = patrols.spawnGroup(city, secondPresets, secondPositions, second, null, ev.id, true);
            if (b.isEmpty()) {
                a.forEach(Entity::discard);
                return false;
            }
            ev.skirmish = new Skirmish(first, a, second, b);
            ev.wavesSpawned = 1;
            ev.lastWaveTick = city.getGameTime();
            placeEventCrate(city, origin, ModBlocks.MEDICAL_CRATE.get().defaultBlockState(), ev.label());
            ev.skirmish.target(city);
            radio(city.getServer(), ev, " — «" + first.displayName() + "» против «" + second.displayName()
                    + "» у " + origin.toShortString() + ".");
            return true;
        }
        return false;
    }

    public void onSkirmishDeath(LivingDeathEvent event) {
        var casualty = event.getEntity();
        if (!(casualty.level() instanceof ServerLevel city) || !casualty.getTags().contains(EasyNpcSpawner.SKIRMISH)) {
            return;
        }
        int id = casualty.getPersistentData().getInt(EasyNpcSpawner.GUARD_ID);
        EventData data = EventData.get(city.getServer());
        for (var current : data.active()) {
            if (current.id == id && current.skirmish != null) {
                var killer = event.getSource().getEntity() instanceof ServerPlayer player ? player : null;
                if (current.skirmish.died(city, current, casualty.getUUID(), killer)) {
                    data.markDirty();
                }
                return;
            }
        }
    }

    private boolean activateEvent(ServerLevel city, EventData.ActiveEvent ev, long now) {
        ev.phase = EventData.Phase.ACTIVE;
        ev.unlockGameTime = now + ev.unlockDelayTicks;
        ev.expireGameTime = now + config.cleanupMinutes() * 1200L;
        if (!city.hasChunkAt(ev.pos)) {
            city.getChunk(ev.pos);
        }

        switch (ev.type) {
            case AIRDROP -> {
                ev.landed = false;
                double startY = ev.pos.getY() + 75.0;
                droppingY.put(ev.id, startY);
                spawnDropVisuals(city, ev, startY);
                radio(city.getServer(), ev, " — сброшен на парашюте у X≈" + ev.approxX + ", Z≈" + ev.approxZ + ".");
            }
            case CONVOY -> {
                placeEventCrate(city, ev.pos, ModBlocks.CONVOY_CRATE.get().defaultBlockState(),
                        ev.label());
                BlockPos medPos = findAirOnlyAdjacent(city, ev.pos, 2, 0);
                if (medPos != null) {
                    placeEventCrate(city, medPos, ModBlocks.MEDICAL_CRATE.get().defaultBlockState(),
                            "Полевая аптечка • " + ev.label());
                    ev.debris.add(medPos);
                }
                placeAirOnlyProp(city, ev, ev.pos.offset(-2, 0, 0),
                        Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true));
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, 2), Blocks.COBBLESTONE_WALL.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(1, 0, 2), Blocks.IRON_BARS.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(-1, 0, -2), Blocks.IRON_BARS.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, -2), Blocks.COBBLESTONE_WALL.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(2, 0, 1), Blocks.REDSTONE_TORCH.defaultBlockState());
                spawnNextGroup(city, ev, now);
                city.playSound(null, ev.pos, SoundEvents.IRON_GOLEM_HURT, SoundSource.HOSTILE, 1.6f, 0.6f);
                radio(city.getServer(), ev, " — бойцы охраняют груз у X≈" + ev.approxX + ", Z≈" + ev.approxZ + ".");
            }
            case SOS -> {
                placeEventCrate(city, ev.pos, ModBlocks.MEDICAL_CRATE.get().defaultBlockState(),
                        ev.label());
                placeAirOnlyProp(city, ev, ev.pos.offset(1, 0, 0), Blocks.REDSTONE_TORCH.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(-1, 0, 0), Blocks.LANTERN.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, 1), Blocks.RED_CARPET.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(0, 0, 2), Blocks.RED_CARPET.defaultBlockState());
                placeAirOnlyProp(city, ev, ev.pos.offset(2, 0, 1),
                        Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true));
                spawnNextGroup(city, ev, now);
                city.playSound(null, ev.pos, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 2.0f, 0.55f);
                radio(city.getServer(), ev, " — заражённые у медлагеря X≈" + ev.approxX + ", Z≈" + ev.approxZ + ".");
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
                spawnNextGroup(city, ev, now);
                city.playSound(null, ev.pos, SoundEvents.RAID_HORN.get(), SoundSource.HOSTILE, 2.5f, 0.72f);
                radio(city.getServer(), ev, " — сирена у X≈" + ev.approxX + ", Z≈" + ev.approxZ
                        + ". Отключите её, когда рубильник станет доступен.");
            }
            case SKIRMISH -> {
                return beginSkirmish(city, ev);
            }
            case HORDE -> {
                ev.expireGameTime = now + HORDE_LIFETIME_TICKS;
                spawnNextGroup(city, ev, now);
                return !ev.guards.isEmpty();
            }
        }
        return true;
    }

    private void landAirdrop(ServerLevel city, EventData.ActiveEvent ev, long now) {
        discardDropVisuals(city, ev.id);
        ev.landed = true;
        ev.unlockGameTime = now + ev.unlockDelayTicks;
        placeAirdropCrate(city, ev.pos, ev.label());
        var patrols = PatrolManager.instance();
        ev.blackDawnAirdrop = ev.eventClass == EventClass.C4 && patrols.spawner() != null
                && patrols.spawner().available() && !patrols.config().c4BlackDawnWaves().isEmpty();
        spawnNextGroup(city, ev, now);
        city.playSound(null, ev.pos, SoundEvents.GENERIC_EXPLODE, SoundSource.WEATHER, 2.0f, 0.65f);
        city.sendParticles(ParticleTypes.EXPLOSION_EMITTER,
                ev.pos.getX() + 0.5, ev.pos.getY() + 0.5, ev.pos.getZ() + 0.5,
                1, 0, 0, 0, 0);
        radio(city.getServer(), ev, " — приземлился у X≈" + ev.approxX + ", Z≈" + ev.approxZ
                + (ev.guardLocked() ? ". Доступ после зачистки и через " : ". Доступ через ")
                + ev.unlockDelayTicks / 20 + " сек.");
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

    private void placeAirdropCrate(ServerLevel city, BlockPos pos, String customName) {
        city.setBlock(pos, ModBlocks.AIRDROP_CRATE.get().defaultBlockState(), 3);
        if (city.getBlockEntity(pos) instanceof AirdropCrateBlockEntity crate) {
            crate.setCustomName(Component.literal(customName));
            crate.setChanged();
        }
    }

    private void placeEventCrate(ServerLevel city, BlockPos pos, BlockState state, String customName) {
        city.setBlock(pos, state, 3);
        if (city.getBlockEntity(pos) instanceof EventCrateBlockEntity crate) {
            crate.setCustomName(Component.literal(customName));
            crate.setEventLocked(true);
        }
    }

    private List<SyncEventZonesPacket.Zone> buildZones(MinecraftServer server) {
        ServerLevel city = server.getLevel(CITY_KEY);
        long now = city == null ? 0L : city.getGameTime();
        long totalLifetime = Math.max(20L, config.cleanupMinutes() * 1200L);
        List<SyncEventZonesPacket.Zone> list = new ArrayList<>();
        for (EventData.ActiveEvent ev : EventData.get(server).active()) {
            if (ev.type == EventType.WAVE && ev.sirenDisabled) {
                continue;
            }
            BlockPos showPos = ev.phase == EventData.Phase.WARNING
                    ? new BlockPos(ev.approxX, ev.pos.getY(), ev.approxZ)
                    : ev.pos;
            int radius = ev.phase == EventData.Phase.WARNING || ev.type == EventType.HORDE ? 2 : 1;
            int state;
            String statusText;
            float progress;
            if (ev.phase == EventData.Phase.WARNING) {
                state = SyncEventZonesPacket.STATE_WARNING;
                long leftSec = Math.max(0, (ev.triggerGameTime - now + 19) / 20);
                statusText = "Ожидается: " + fmtSec(leftSec);
                progress = 1.0f;
            } else if (ev.type == EventType.AIRDROP && !ev.landed) {
                state = SyncEventZonesPacket.STATE_LOCKED;
                statusText = "Снижается на парашюте";
                progress = 1.0f;
            } else if (ev.type == EventType.HORDE) {
                state = SyncEventZonesPacket.STATE_SIREN;
                statusText = "Волна " + ev.wavesSpawned + "/3 • заражённых " + ev.guardsRemaining();
                progress = Math.min(1f, (float) Math.max(0, ev.expireGameTime - now) / HORDE_LIFETIME_TICKS);
            } else if (ev.guardLocked() && ev.guardsRemaining() > 0) {
                state = SyncEventZonesPacket.STATE_LOCKED;
                statusText = "Осталось охраны: " + ev.guardsRemaining();
                progress = Math.min(1.0f, (float) Math.max(0, ev.unlockGameTime - now) / ev.unlockDelayTicks);
            } else if (now < ev.unlockGameTime) {
                state = SyncEventZonesPacket.STATE_LOCKED;
                long unlockTotal = Math.max(20L, ev.unlockDelayTicks);
                long leftTicks = Math.max(0, ev.unlockGameTime - now);
                statusText = "Разблокировка: " + fmtSec((leftTicks + 19) / 20);
                progress = Math.min(1.0f, (float) leftTicks / unlockTotal);
            } else {
                state = ev.type == EventType.WAVE ? SyncEventZonesPacket.STATE_SIREN : SyncEventZonesPacket.STATE_UNLOCKED;
                long leftTicks = Math.max(0, ev.expireGameTime - now);
                statusText = ev.type == EventType.WAVE
                        ? "Волна " + ev.wavesSpawned + "/" + ev.totalWaves() + " • отключи!"
                        : "Открыт • " + fmtSec((leftTicks + 19) / 20);
                progress = Math.min(1.0f, (float) leftTicks / totalLifetime);
            }
            list.add(new SyncEventZonesPacket.Zone(
                    ev.id, ev.type.id(), ev.label(), ev.eventClass,
                    showPos.getX() >> 4, showPos.getZ() >> 4, radius, state,
                    statusText, progress, showPos.getX(), showPos.getY(), showPos.getZ()));
        }
        for (MarketDrop md : marketDrops) {
            if (!md.level.dimension().equals(CITY_KEY)) {
                continue;
            }
            list.add(new SyncEventZonesPacket.Zone(
                    md.fakeZoneId, "market", "Заказ: " + md.label, null,
                    md.target.getX() >> 4, md.target.getZ() >> 4, 0,
                    SyncEventZonesPacket.STATE_UNLOCKED,
                    md.landed ? "Приземлился" : "Снижается", 1.0f,
                    md.target.getX(), md.target.getY(), md.target.getZ()));
        }
        return list;
    }

    private static String fmtSec(long total) {
        long m = total / 60;
        long s = total % 60;
        return m > 0 ? String.format("%d:%02d", m, s) : (s + "с");
    }

    private void syncZones(MinecraftServer server) {
        List<SyncEventZonesPacket.Zone> zones = buildZones(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.serverLevel().dimension().location().equals(CITY_ID)) {
                ModNetwork.sendZonesToPlayer(player, zones);
            } else {
                ModNetwork.sendZonesToPlayer(player, List.of());
            }
        }
    }

    private void spawnNextGroup(ServerLevel city, EventData.ActiveEvent ev, long now) {
        EventClass kind = ev.eventClass;
        int wave = ev.wavesSpawned++;
        ev.lastWaveTick = now;
        if (ev.type == EventType.HORDE) {
            for (ServerPlayer player : city.players()) {
                if (hordePlayer(player) && player.blockPosition().distSqr(ev.pos) <= 64 * 64) {
                    ev.hordePlayers.putIfAbsent(player.getUUID(), 0);
                }
            }
            for (int i = 0; i < 3 + kind.ordinal(); i++) {
                spawnMobNear(city, ev, EntityType.ZOMBIE, 8, 21, false, false);
            }
            spawnMobNear(city, ev, zombieVariant(wave == 0 ? "runner_zombie" : "sword_zombie"), 8, 21, false, false);
            spawnMobNear(city, ev, zombieVariant("brute_zombie"), 8, 21, false, false);
            if (kind != EventClass.C1 || wave == 2) {
                spawnMobNear(city, ev, EntityType.ZOMBIE, 8, 21, true, false);
            }
            radio(city.getServer(), ev, " — волна " + (wave + 1) + "/3 у " + ev.pos.toShortString() + ".");
            city.playSound(null, ev.pos, SoundEvents.RAID_HORN.get(), SoundSource.HOSTILE, 2f, 0.72f);
            return;
        }
        if (ev.blackDawnAirdrop) {
            var patrols = PatrolManager.instance();
            var waves = patrols.config().c4BlackDawnWaves();
            if (wave < waves.size()) {
                List<String> presets = waves.get(wave);
                var positions = patrols.formation(city, ev.pos, presets.size(), 12);
                if (positions.size() != presets.size()) {
                    positions = patrols.formation(city, ev.pos, presets.size(), 16, 20);
                }
                var guards = patrols.spawnGroup(city, presets, positions, Faction.BLACK_DAWN, null, ev.id, false);
                if (!guards.isEmpty()) {
                    for (Mob guard : guards) {
                        guard.getPersistentData().putLong(GUARD_POS_TAG, ev.pos.asLong());
                        if (ev.guardLocked()) {
                            ev.guards.add(guard.getUUID());
                        }
                    }
                    radio(city.getServer(), ev, " — Чёрный Рассвет у груза, волна " + (wave + 1) + ".");
                    return;
                }
            }
            if (wave != 0) {
                return;
            }
            ev.blackDawnAirdrop = false;
        }
        var composition = new Random(ev.guardSeed);
        if (ev.type == EventType.CONVOY) {
            EntityType<?> soldier = BuiltInRegistries.ENTITY_TYPE.getOptional(
                    ResourceLocation.fromNamespaceAndPath("biomesoldiers",
                            kind == EventClass.C1 ? "soldier" : "swat_soldier")).orElse(null);
            if (soldier != null) {
                int count = waveShare(EventClass.between(composition, kind.soldiersMin, kind.soldiersMax), wave, ev.totalWaves());
                for (int i = 0; i < count; i++) {
                    spawnMobNear(city, ev, soldier, 3, 8, false, true);
                }
                return;
            }
        }

        int zombies = EventClass.between(composition, kind.zombiesMin, kind.zombiesMax);
        int runners = kind == EventClass.C4 ? 3 : kind == EventClass.C3 ? 1 : 0;
        EntityType<?> runner = zombieVariant("runner_zombie");
        List<EntityType<?>> mix = ev.type == EventType.AIRDROP && kind == EventClass.C3
                ? List.of(zombieVariant("brute_zombie"), zombieVariant("sword_zombie"), runner) : List.of();
        for (int i = 0; i < waveShare(zombies, wave, ev.totalWaves()); i++) {
            spawnMobNear(city, ev, i < mix.size() ? mix.get(i) : EntityType.ZOMBIE, 4, 11, false, false);
        }
        for (int i = 0; i < waveShare(kind.elites, wave, ev.totalWaves()); i++) {
            spawnMobNear(city, ev, EntityType.ZOMBIE, 4, 11, true, false);
        }
        for (int i = 0; i < waveShare(runners, wave, ev.totalWaves()); i++) {
            spawnMobNear(city, ev, runner, 4, 11, false, false);
        }
    }

    private static EntityType<?> zombieVariant(String id) {
        return BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.fromNamespaceAndPath("zombies_plus", id))
                .orElse(EntityType.ZOMBIE);
    }

    private static int waveShare(int total, int wave, int waves) {
        return total * (wave + 1) / waves - total * wave / waves;
    }

    private void spawnMobNear(ServerLevel city, EventData.ActiveEvent ev, EntityType<?> type,
                              int minR, int maxR, boolean elite, boolean hostileConvoy) {
        BlockPos center = ev.pos;
        for (int attempt = 0; attempt < 6; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            int dist = minR + random.nextInt(Math.max(1, maxR - minR + 1));
            int x = center.getX() + (int) Math.round(Math.cos(angle) * dist);
            int z = center.getZ() + (int) Math.round(Math.sin(angle) * dist);
            if (ev.type == EventType.HORDE && !city.hasChunkAt(new BlockPos(x, center.getY(), z))) {
                continue;
            }
            int y = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos spawnPos = new BlockPos(x, y, z);
            if (ev.type == EventType.HORDE && (ZoneManager.isSafe(city, spawnPos)
                    || claims != null && claims.at(city, spawnPos) != ClaimProtection.State.UNCLAIMED)) {
                continue;
            }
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
                mob.getPersistentData().putInt(GUARD_ID_TAG, ev.id);
                mob.getPersistentData().putLong(GUARD_POS_TAG, center.asLong());
                if (ev.type == EventType.HORDE) {
                    mob.addTag(HORDE_GUARD);
                }
                if (hostileConvoy) {
                    mob.getPersistentData().putBoolean(CONVOY_HOSTILE_TAG, true);
                    if (ev.eventClass == EventClass.C1) {
                        setBaseAttr(mob.getAttribute(Attributes.MAX_HEALTH), 16.0);
                        setBaseAttr(mob.getAttribute(Attributes.ARMOR), 0.0);
                        mob.setHealth(mob.getMaxHealth());
                    }
                }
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
                }
            }
            if (city.addFreshEntity(entity)) {
                if (ev.guardLocked() || ev.type == EventType.HORDE) {
                    ev.guards.add(entity.getUUID());
                }
                return;
            }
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

    public boolean spawnMarketDrop(ServerLevel city, ServerPlayer player, List<ItemStack> cargo, String label) {
        return spawnMarketDrop(city, player.blockPosition(), cargo, label);
    }

    public boolean spawnMarketDrop(ServerLevel city, BlockPos base, List<ItemStack> cargo, String label) {
        BlockPos spot = validMarketSpot(city, base) ? base : null;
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
            if (validMarketSpot(city, cand)) {
                spot = cand;
                break;
            }
        }
        if (spot == null || cargo.size() > AirdropCrateBlockEntity.SLOTS) {
            return false;
        }
        double startY = spot.getY() + 30.0;
        MarketDrop md = new MarketDrop(nextMarketZoneId++, city, spot, cargo, label, startY);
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
        return true;
    }

    private boolean validMarketSpot(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getBlockState(pos).isAir() && level.getBlockState(pos.below()).isSolid()
                && marketDrops.stream().noneMatch(drop -> drop.level == level && drop.target.equals(pos));
    }

    private void placeMarketCrate(ServerLevel city, MarketDrop md) {
        if (city.isEmptyBlock(md.target) && city.setBlock(md.target, ModBlocks.AIRDROP_CRATE.get().defaultBlockState()
                .setValue(AirdropCrateBlock.LOCKED, false), 3)
                && city.getBlockEntity(md.target) instanceof AirdropCrateBlockEntity crate) {
            crate.setCustomName(Component.literal("§aЗаказ: " + md.label));
            for (int i = 0; i < Math.min(crate.getContainerSize(), md.cargo.size()); i++) {
                crate.setItem(i, md.cargo.get(i).copy());
            }
            crate.setChanged();
            md.cratePlaced = true;
        } else {
            for (ItemStack stack : md.cargo) {
                net.minecraft.world.Containers.dropItemStack(city, md.target.getX() + 0.5, md.target.getY() + 1,
                        md.target.getZ() + 0.5, stack.copy());
            }
        }
    }

    private void tickMarketDrops(MinecraftServer server) {
        for (MarketDrop md : marketDrops) {
            if (md.landed) {
                continue;
            }
            ServerLevel city = md.level;
            long now = city.getGameTime();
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
                placeMarketCrate(city, md);
                city.playSound(null, md.target, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.0f, 1.2f);
                city.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, cx, md.target.getY() + 0.8, cz, 8, 0.2, 0.5, 0.2, 0.02);
                broadcast(server, Component.literal("§a[104.2 FM] §fПосылка «" + md.label + "» приземлилась у §f"
                        + md.target.getX() + " " + md.target.getY() + " " + md.target.getZ()
                        + " §7(исчезнет через 2 мин или сразу после опустошения)."));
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

    private boolean expireMarketDrops() {
        return marketDrops.removeIf(md -> {
            if (!md.landed) {
                return false;
            }
            ServerLevel level = md.level;
            long now = level.getGameTime();
            if (md.cratePlaced && md.expireGameTime - now > EMPTY_MARKET_GRACE_TICKS && level.hasChunkAt(md.target)
                    && isCrateEmpty(level, md.target)) {
                md.expireGameTime = now + EMPTY_MARKET_GRACE_TICKS;
            }
            if (now < md.expireGameTime) {
                return false;
            }
            if (md.cratePlaced) {
                removeOrQueue(level, EventData.marketCleanup(level), md.target);
            }
            return true;
        });
    }

    static void radio(MinecraftServer server, EventData.ActiveEvent ev, String text) {
        broadcast(server, Component.literal("§6[104.2 FM] " + ev.eventClass.chatColor() + ev.label() + "§f" + text));
    }

    private static void broadcast(MinecraftServer server, Component msg) {
        PdaManager.recordRadio(msg.getString());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(msg);
        }
        server.sendSystemMessage(msg);
    }
}
