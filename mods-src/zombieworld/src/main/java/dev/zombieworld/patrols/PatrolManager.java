package dev.zombieworld.patrols;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.zombieworld.events.EventData;
import dev.zombieworld.events.EventManager;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.loot.ClaimProtection;
import dev.zombieworld.zones.ZoneData;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

public final class PatrolManager {
    private static final ResourceKey<Level> CITY = ResourceKey.create(Registries.DIMENSION, ZoneManager.CITY_ID);
    private static final int LEASH = 160;
    private static PatrolManager instance;

    private static final class Member {
        int waypoint;
        int direction = 1;
    }

    private static final class Patrol {
        final BlockPos origin;
        final List<BlockPos> route;
        final Map<UUID, Member> members = new HashMap<>();
        long expires;
        long lastPlayer;
        boolean extended;

        Patrol(BlockPos origin, List<BlockPos> route, long now, long lifetime) {
            this.origin = origin;
            this.route = route;
            expires = now + lifetime;
            lastPlayer = now;
        }
    }

    private final Random random = new Random();
    private final Map<UUID, Patrol> patrols = new HashMap<>();
    private PatrolConfig config = PatrolConfig.DISABLED;
    private EasyNpcSpawner spawner;
    private ClaimProtection claims;
    private long nextSpawn;
    private boolean ready;

    public PatrolManager() {
        instance = this;
    }

    public static PatrolManager instance() {
        return instance;
    }

    public PatrolConfig config() {
        return config;
    }

    public EasyNpcSpawner spawner() {
        return spawner;
    }

    public void started(ServerStartedEvent event) {
        config = PatrolConfig.load();
        spawner = new EasyNpcSpawner();
        claims = new ClaimProtection();
        clear(event.getServer());
        ready = true;
        ServerLevel city = event.getServer().getLevel(CITY);
        if (city != null) {
            var stale = new ArrayList<Entity>();
            for (Entity entity : city.getAllEntities()) {
                if (staleGuard(city, entity)) {
                    stale.add(entity);
                }
            }
            stale.forEach(Entity::discard);
        }
        nextSpawn = ticks(event.getServer()) + spawnDelay();
    }

    public void stopping(ServerStoppingEvent event) {
        clear(event.getServer());
        ready = false;
    }

    private int clear(MinecraftServer server) {
        patrols.clear();
        var loaded = new ArrayList<Entity>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity.getTags().contains(EasyNpcSpawner.PATROL)) {
                    loaded.add(entity);
                }
            }
        }
        loaded.forEach(Entity::discard);
        return loaded.size();
    }

    public void joined(EntityJoinLevelEvent event) {
        if (!event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity.getTags().contains(EasyNpcSpawner.PATROL)) {
            var tag = entity.getPersistentData();
            Patrol patrol = tag.hasUUID(EasyNpcSpawner.PATROL_GROUP)
                    ? patrols.get(tag.getUUID(EasyNpcSpawner.PATROL_GROUP)) : null;
            if (patrol == null || !patrol.members.containsKey(entity.getUUID())) {
                event.setCanceled(true);
            }
        } else if (ready && staleGuard(level, entity)) {
            event.setCanceled(true);
        }
    }

    private static boolean staleGuard(ServerLevel level, Entity entity) {
        if (!entity.getTags().contains(EasyNpcSpawner.GUARD_ID)) {
            return false;
        }
        int id = entity.getPersistentData().getInt(EasyNpcSpawner.GUARD_ID);
        return !level.dimension().equals(CITY)
                || EventData.get(level.getServer()).active().stream().noneMatch(ev -> ev.id == id);
    }

    public void onDeath(LivingDeathEvent event) {
        var tag = event.getEntity().getPersistentData();
        if (tag.hasUUID(EasyNpcSpawner.PATROL_GROUP)) {
            Patrol patrol = patrols.get(tag.getUUID(EasyNpcSpawner.PATROL_GROUP));
            if (patrol != null) {
                patrol.members.remove(event.getEntity().getUUID());
            }
        }
    }

    public void tick(TickEvent.ServerTickEvent event) {
        var server = event.getServer();
        long now = ticks(server);
        if (!ready || event.phase != TickEvent.Phase.END || now % 20 != 0) {
            return;
        }
        ServerLevel city = server.getLevel(CITY);
        if (city == null) {
            return;
        }
        patrols.values().removeIf(patrol -> !maintain(city, patrol, now));
        if (!config.enabled() || !spawner.available() || now < nextSpawn) {
            return;
        }
        nextSpawn = now + spawnDelay();
        var players = new ArrayList<>(city.players());
        Collections.shuffle(players, random);
        for (var player : players) {
            if (player.isAlive() && !player.isCreative() && !player.isSpectator()
                    && place(city, player.blockPosition(), null, false, now)) {
                break;
            }
        }
    }

    private boolean maintain(ServerLevel city, Patrol patrol, long now) {
        if (patrol.members.isEmpty()) {
            return false;
        }
        var members = patrol.members.keySet().stream().map(city::getEntity)
                .filter(Mob.class::isInstance).map(Mob.class::cast).filter(Mob::isAlive).toList();
        double radius = config.despawnNoPlayersRadius();
        if (city.players().stream().anyMatch(player -> player.isAlive() && !player.isSpectator()
                && (members.isEmpty() ? within(player, patrol.origin, radius) : members.stream()
                .anyMatch(mob -> mob.distanceToSqr(player) <= radius * radius)))) {
            patrol.lastPlayer = now;
        }
        if (now >= patrol.expires && !patrol.extended
                && members.stream().anyMatch(mob -> mob.getTarget() != null && mob.getTarget().isAlive())) {
            patrol.extended = true;
            patrol.expires += config.combatGraceMinutes() * 1200L;
        }
        if (now >= patrol.expires || now - patrol.lastPlayer >= config.despawnNoPlayersSeconds() * 20L) {
            members.forEach(Entity::discard);
            return false;
        }
        for (Mob mob : members) {
            if (!within(mob, patrol.origin, LEASH)) {
                mob.getNavigation().stop();
                mob.setTarget(null);
                if (city.hasChunkAt(patrol.origin)) {
                    mob.moveTo(patrol.origin.getX() + 0.5, patrol.origin.getY(), patrol.origin.getZ() + 0.5,
                            mob.getYRot(), 0);
                } else {
                    mob.discard();
                    patrol.members.remove(mob.getUUID());
                }
                continue;
            }
            if (mob.getTarget() != null && mob.getTarget().isAlive()) {
                continue;
            }
            Member member = patrol.members.get(mob.getUUID());
            BlockPos waypoint = patrol.route.get(member.waypoint);
            if (within(mob, waypoint, 4) && patrol.route.size() > 1) {
                if (member.waypoint + member.direction < 0 || member.waypoint + member.direction >= patrol.route.size()) {
                    member.direction = -member.direction;
                }
                member.waypoint += member.direction;
                waypoint = patrol.route.get(member.waypoint);
            }
            if (city.hasChunkAt(waypoint)) {
                mob.getNavigation().moveTo(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5, 1.0);
            }
        }
        return true;
    }

    private boolean place(ServerLevel city, BlockPos anchor, Faction requested, boolean here, long now) {
        if (patrols.size() >= config.maxGlobalPatrols()
                || nearby(city, anchor) >= config.maxPatrolsNearPlayer()) {
            return false;
        }
        for (int attempt = 0; attempt < (here ? 1 : 24); attempt++) {
            BlockPos probe = here ? anchor : offset(anchor, config.spawnMinDistance(), config.spawnMaxDistance());
            BlockPos origin = surface(city, probe.getX(), probe.getZ());
            if (origin == null || here && Math.abs(origin.getY() - anchor.getY()) > 1
                    || !here && !distanceWithin(origin, anchor, config.spawnMinDistance(), config.spawnMaxDistance())
                    || city.players().stream().anyMatch(p -> !p.isSpectator() && within(p, origin, config.nearPlayerRadiusBlocks())
                    && nearby(city, p.blockPosition()) >= config.maxPatrolsNearPlayer())) {
                continue;
            }
            var tier = config.tiers().get(ZoneManager.tierAt(city.getServer(), origin.getX(), origin.getZ()));
            if (tier == null) {
                continue;
            }
            var route = route(city, origin);
            if (route.size() != config.waypointCount()) {
                continue;
            }
            var faction = requested == null ? tier.choose(random) : requested;
            var ids = tier.members(faction, random.nextInt(tier.minSize(), tier.maxSize() + 1), random);
            var positions = formation(city, origin, ids.size(), 4);
            if (positions.size() != ids.size()) {
                continue;
            }
            var group = UUID.randomUUID();
            var patrol = new Patrol(origin, route, now, config.lifetimeMinutes() * 1200L);
            var spawned = spawnGroup(city, ids, positions, faction, group, 0, false);
            if (spawned.isEmpty()) {
                continue;
            }
            spawned.forEach(mob -> patrol.members.put(mob.getUUID(), new Member()));
            patrols.put(group, patrol);
            return true;
        }
        return false;
    }

    public List<Mob> spawnGroup(ServerLevel city, List<String> presets, List<BlockPos> positions, Faction faction,
                                UUID patrol, int event, boolean skirmish) {
        if (spawner == null || positions.size() != presets.size()) {
            return List.of();
        }
        var spawned = new ArrayList<Mob>();
        for (int i = 0; i < presets.size(); i++) {
            Mob npc = spawner.spawn(city, presets.get(i), positions.get(i), faction, patrol, event, skirmish);
            if (npc == null) {
                spawned.forEach(Entity::discard);
                return List.of();
            }
            spawned.add(npc);
        }
        return spawned;
    }

    private int nearby(ServerLevel city, BlockPos anchor) {
        double radius = config.nearPlayerRadiusBlocks();
        return (int) patrols.values().stream().filter(patrol -> distanceWithin(patrol.origin, anchor, 0, radius)
                || patrol.members.keySet().stream().map(city::getEntity).anyMatch(entity -> entity != null
                        && within(entity, anchor, radius))).count();
    }

    public List<BlockPos> formation(ServerLevel city, BlockPos center, int count, int radius) {
        return formation(city, center, count, radius, 4);
    }

    public List<BlockPos> formation(ServerLevel city, BlockPos center, int count, int radius, int heightDifference) {
        var result = new ArrayList<BlockPos>();
        Set<BlockPos> tested = new HashSet<>();
        for (int attempt = 0; attempt < 96 && result.size() < count; attempt++) {
            BlockPos candidate = offset(center, 1, radius);
            if (!tested.add(candidate)) {
                continue;
            }
            BlockPos spot = surface(city, candidate.getX(), candidate.getZ());
            if (spot != null && Math.abs(spot.getY() - center.getY()) <= heightDifference) {
                result.add(spot);
            }
        }
        return result;
    }

    private List<BlockPos> route(ServerLevel city, BlockPos origin) {
        List<BlockPos> route = new ArrayList<>();
        BlockPos previous = origin;
        for (int attempts = 0; attempts < 100 && route.size() < config.waypointCount(); attempts++) {
            BlockPos probe = offset(previous, config.waypointMinStep(), config.waypointMaxStep());
            BlockPos spot = surface(city, probe.getX(), probe.getZ());
            if (spot != null && Math.abs(spot.getY() - previous.getY()) <= 5 && !route.contains(spot)
                    && distanceWithin(spot, previous, config.waypointMinStep(), config.waypointMaxStep())
                    && distanceWithin(spot, origin, 0, LEASH - 16)) {
                route.add(spot);
                previous = spot;
            }
        }
        return route;
    }

    public BlockPos surface(ServerLevel city, int x, int z) {
        if (!city.hasChunkAt(new BlockPos(x, 64, z)) || !EventManager.instance().insideCity(x, z)) {
            return null;
        }
        int y = city.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        var pos = new BlockPos(x, y, z);
        if (y <= city.getMinBuildHeight() + 1 || y >= city.getMaxBuildHeight() - 2
                || !city.getBlockState(pos).isAir() || !city.getBlockState(pos.above()).isAir()
                || !city.getBlockState(pos.below()).isFaceSturdy(city, pos.below(), net.minecraft.core.Direction.UP)
                || !city.getFluidState(pos.below()).isEmpty()
                || claims == null || claims.at(city, pos) != ClaimProtection.State.UNCLAIMED) {
            return null;
        }
        for (var zone : ZoneData.get(city.getServer()).all()) {
            if (zone.tier().isSafe() && nearZone(zone, x, z, config.safeZoneBufferBlocks())) {
                return null;
            }
        }
        return pos;
    }

    private static boolean nearZone(ZoneData.ZoneEntry zone, int x, int z, int buffer) {
        if (zone.shape() == ZoneData.Shape.CIRCLE) {
            return Math.hypot((double) x - zone.centerX(), (double) z - zone.centerZ()) <= zone.radius() + buffer;
        }
        int dx = x - net.minecraft.util.Mth.clamp(x, zone.minX(), zone.maxX());
        int dz = z - net.minecraft.util.Mth.clamp(z, zone.minZ(), zone.maxZ());
        return Math.hypot(dx, dz) <= buffer;
    }

    private BlockPos offset(BlockPos from, int min, int max) {
        double angle = random.nextDouble() * 2 * Math.PI;
        int distance = random.nextInt(min, max + 1);
        return from.offset((int) Math.round(Math.cos(angle) * distance), 0,
                (int) Math.round(Math.sin(angle) * distance));
    }

    private static boolean distanceWithin(BlockPos a, BlockPos b, double min, double max) {
        double distance = Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
        return distance >= min && distance <= max;
    }

    private static boolean within(Entity entity, BlockPos pos, double radius) {
        return entity.distanceToSqr(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5) <= radius * radius;
    }

    private static long ticks(MinecraftServer server) {
        return Integer.toUnsignedLong(server.getTickCount());
    }

    private long spawnDelay() {
        return random.nextInt(config.spawnIntervalMinSeconds(), config.spawnIntervalMaxSeconds() + 1) * 20L;
    }

    public void register(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> spawn = Commands.literal("spawn");
        for (Faction faction : Faction.values()) {
            spawn.then(Commands.literal(faction.id()).executes(ctx -> spawn(ctx.getSource(), faction, false))
                    .then(Commands.literal("here").executes(ctx -> spawn(ctx.getSource(), faction, true))));
        }
        event.getDispatcher().register(Commands.literal("zwpatrol").requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> {
                    var source = ctx.getSource();
                    long seconds = Math.max(0L, nextSpawn - ticks(source.getServer())) / 20L;
                    boolean automatic = ready && config.enabled() && spawner.available();
                    source.sendSuccess(() -> Component.literal("Патрули " + patrols.size() + "/" + config.maxGlobalPatrols()
                            + (automatic ? " · автоспавн через " + seconds + " с" : " · автоспавн выключен")), false);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    int count = clear(ctx.getSource().getServer());
                    ctx.getSource().sendSuccess(() -> Component.literal("Удалено патрульных: " + count), true);
                    return 1;
                }))
                .then(spawn));
    }

    private int spawn(CommandSourceStack source, Faction faction, boolean here) {
        if (!ready || !spawner.available() || !source.getLevel().dimension().equals(CITY)
                || !place(source.getLevel(), BlockPos.containing(source.getPosition()), faction, here, ticks(source.getServer()))) {
            source.sendFailure(Component.literal("Патруль не создан. Проверьте измерение, поверхность, маршрут и лимиты."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Патруль фракции «" + faction.displayName() + "» создан."), true);
        return 1;
    }
}
