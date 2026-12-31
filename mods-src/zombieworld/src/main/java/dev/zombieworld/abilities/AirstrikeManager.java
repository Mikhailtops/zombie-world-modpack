package dev.zombieworld.abilities;

import com.mojang.logging.LogUtils;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionNpcs;
import dev.zombieworld.pda.PdaManager;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.joml.Vector3f;
import org.joml.Quaternionf;

public final class AirstrikeManager {
    private static final DustParticleOptions FLARE_ORANGE = new DustParticleOptions(new Vector3f(1.0f, 0.32f, 0.08f), 2.1f);
    private static final DustParticleOptions FLARE_RED = new DustParticleOptions(new Vector3f(1.0f, 0.12f, 0.12f), 1.9f);
    private static final DustParticleOptions RING_SMOKE = new DustParticleOptions(new Vector3f(0.32f, 0.28f, 0.25f), 2.4f);

    private static final int APPROACH_START = 70;   // 3.5s
    private static final int WHISTLE_START = 100;   // 5.0s
    private static final int IMPACT_START = 120;    // 6.0s
    private static final int IMPACT_COUNT = 7;      // 7 carpet bombs
    private static final int IMPACT_INTERVAL = 7;   // every 0.35s
    private static final int IMPACT_END = IMPACT_START + IMPACT_COUNT * IMPACT_INTERVAL;
    private static final int AFTERMATH_END = 300;   // 15.0s
    private static final int FLYBY_END = IMPACT_START + 25;
    private static final String AIRCRAFT_TAG = "zw_airstrike_flyby";
    private static final ResourceLocation A10_ID = ResourceLocation.parse("superbwarfare:a_10a");
    private static EntityType<?> aircraftType;

    private static final class Strike {
        final ServerLevel level;
        final BlockPos center;
        final UUID callerId;
        final String callerName;
        final double dirX;
        final double dirZ;
        final List<BlockPos> targets;
        final Set<UUID> killed = new HashSet<>();
        final List<Entity> aircraft = new ArrayList<>();
        int age;
        int impactsDone;
        int lastCountdownSec = 99;
        boolean approachSoundPlayed;
        boolean whistlePlayed;
        boolean reportSent;

        Strike(ServerLevel level, BlockPos center, UUID callerId, String callerName, double angle) {
            this.level = level;
            this.center = center;
            this.callerId = callerId;
            this.callerName = callerName;
            this.dirX = Math.cos(angle);
            this.dirZ = Math.sin(angle);
            this.targets = new ArrayList<>();
            for (int i = 0; i < IMPACT_COUNT; i++) {
                double offset = (i - (IMPACT_COUNT - 1) / 2.0) * 3.0;
                int x = center.getX() + (int) Math.round(dirX * offset);
                int z = center.getZ() + (int) Math.round(dirZ * offset);
                int y = level.hasChunkAt(new BlockPos(x, 64, z))
                        ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
                        : center.getY();
                targets.add(new BlockPos(x, Math.max(level.getMinBuildHeight() + 2, y), z));
            }
        }
    }

    private static final List<Strike> ACTIVE = new ArrayList<>();
    private static final Random RANDOM = new Random();

    private AirstrikeManager() {}

    public static BlockPos findTarget(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        HitResult hit = player.pick(64.0, 1.0f, false);
        BlockPos candidate;
        if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
            candidate = blockHit.getBlockPos();
        } else {
            Vec3 look = player.getLookAngle();
            double len = Math.hypot(look.x, look.z);
            double nx = len < 0.01 ? 1.0 : look.x / len;
            double nz = len < 0.01 ? 0.0 : look.z / len;
            int x = player.getBlockX() + (int) Math.round(nx * 24.0);
            int z = player.getBlockZ() + (int) Math.round(nz * 24.0);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            candidate = new BlockPos(x, y, z);
        }
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, candidate.getX(), candidate.getZ());
        return new BlockPos(candidate.getX(), Math.max(level.getMinBuildHeight() + 2, y), candidate.getZ());
    }

    public static boolean callStrike(ServerPlayer player, BlockPos target, String sourceLabel) {
        ServerLevel level = player.serverLevel();
        if (ZoneManager.isSafe(level, target)) {
            player.displayClientMessage(Component.literal("§c[Авиаудар] Запрещён внутри безопасной зоны!"), true);
            return false;
        }
        if (!level.hasChunkAt(target) || ACTIVE.size() >= 16) {
            player.displayClientMessage(Component.literal("§e[Авиаудар] Борт не может принять эту наводку."), true);
            return false;
        }
        double angle = RANDOM.nextDouble() * Math.PI * 2.0;
        Strike strike = new Strike(level, target, player.getUUID(), player.getGameProfile().getName(), angle);
        ACTIVE.add(strike);

        // Tactical designation sound & broadcast
        playSafeCustomSound(level, target, "zombieworld:radio_alert_bd", 1.8f, 0.95f);
        level.playSound(null, target, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.MASTER, 2.0f, 1.4f);
        level.playSound(null, target, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.MASTER, 2.2f, 0.6f);

        String msg = "§6[104.2 FM] §cАвианаводка (" + sourceLabel + ")! §fКвадрат "
                + target.getX() + ", " + target.getZ() + " — освободите зону, прилёт через §e6 сек§f!";
        for (ServerPlayer nearby : nearbyPlayers(level, target, 140)) {
            nearby.sendSystemMessage(Component.literal(msg));
            nearby.connection.send(new ClientboundSetTitlesAnimationPacket(6, 36, 12));
            nearby.connection.send(new ClientboundSetTitleTextPacket(Component.literal("§c▲ АВИАУДАР ▲")));
            nearby.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal("§eПокиньте зону " + target.getX() + ", " + target.getZ() + "!")));
        }
        PdaManager.recordRadio("Авиаудар (" + sourceLabel + ") в " + target.getX() + ", " + target.getZ());
        return true;
    }

    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ACTIVE.isEmpty()) {
            return;
        }
        ACTIVE.removeIf(strike -> !tickStrike(event.getServer(), strike));
    }

    public static void stopping(ServerStoppingEvent event) {
        ACTIVE.forEach(AirstrikeManager::discardAircraft);
        ACTIVE.clear();
        aircraftType = null;
    }

    public static void started(ServerStartedEvent event) {
        aircraftType = BuiltInRegistries.ENTITY_TYPE.getOptional(A10_ID).orElse(null);
    }

    public static void entityJoined(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.loadedFromDisk()
                && event.getEntity().getTags().contains(AIRCRAFT_TAG)) {
            event.setCanceled(true);
        }
    }

    private static boolean tickStrike(MinecraftServer server, Strike s) {
        ServerLevel level = s.level;
        BlockPos c = s.center;
        int age = s.age++;

        // Phase 1: Rising orange-red designation flare + countdown (0..6s)
        if (age < IMPACT_START) {
            if (age % 2 == 0) {
                for (int h = 0; h < 22; h += 3) {
                    level.sendParticles(h % 6 == 0 ? FLARE_ORANGE : FLARE_RED,
                            c.getX() + 0.5, c.getY() + 0.8 + h, c.getZ() + 0.5,
                            4, 0.25, 0.8, 0.25, 0.01);
                }
                level.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE,
                        c.getX() + 0.5, c.getY() + 1.0, c.getZ() + 0.5,
                        6, 0.35, 1.4, 0.35, 0.05);
            }
            int secLeft = Math.max(1, (IMPACT_START - age + 19) / 20);
            if (secLeft != s.lastCountdownSec) {
                s.lastCountdownSec = secLeft;
                Component bar = Component.literal("§c▲ АВИАУДАР ЧЕРЕЗ §e" + secLeft + " с §c▲  §7(" + c.getX() + ", " + c.getZ() + ")");
                for (ServerPlayer p : nearbyPlayers(level, c, 90)) {
                    p.displayClientMessage(bar, true);
                    p.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.MASTER, 0.9f, 1.1f + (6 - secLeft) * 0.12f);
                }
            }
        }

        // Phase 2: High-altitude jet flyby contrails + roar (3.5s..7.0s)
        if (age >= APPROACH_START && age <= FLYBY_END) {
            double progress = (age - APPROACH_START) / (double) (FLYBY_END - APPROACH_START);
            double along = (progress - 0.5) * 140.0;
            double jx = c.getX() + 0.5 + s.dirX * along;
            double jz = c.getZ() + 0.5 + s.dirZ * along;
            double jy = c.getY() + 42.0 - Math.sin(progress * Math.PI) * 4.0;
            if (age == APPROACH_START) {
                spawnAircraft(s, jx, jy, jz);
            }
            s.aircraft.forEach(entity -> entity.setPos(jx, jy, jz));
            double px = -s.dirZ * 3.5;
            double pz = s.dirX * 3.5;
            // Twin contrails + faint afterburner flicker
            level.sendParticles(ParticleTypes.CLOUD, jx + px, jy, jz + pz, 5, 0.4, 0.25, 0.4, 0.02);
            level.sendParticles(ParticleTypes.CLOUD, jx - px, jy, jz - pz, 5, 0.4, 0.25, 0.4, 0.02);
            level.sendParticles(ParticleTypes.FLAME, jx - s.dirX * 2.5, jy - 0.2, jz - s.dirZ * 2.5, 4, 0.3, 0.2, 0.3, 0.02);
            if (!s.approachSoundPlayed) {
                s.approachSoundPlayed = true;
                for (ServerPlayer p : nearbyPlayers(level, c, 150)) {
                    p.playNotifySound(SoundEvents.ELYTRA_FLYING, SoundSource.MASTER, 2.2f, 0.45f);
                    p.playNotifySound(SoundEvents.ENDER_DRAGON_GROWL, SoundSource.MASTER, 1.3f, 0.55f);
                }
            }
            if (age % 12 == 0) {
                level.playSound(null, c, SoundEvents.BLAZE_SHOOT, SoundSource.MASTER, 2.5f, 0.35f);
            }
        }
        if (age == FLYBY_END + 1) {
            discardAircraft(s);
        }

        // Phase 3: Falling bomb whistle (5.0s..6.0s)
        if (age >= WHISTLE_START && !s.whistlePlayed) {
            s.whistlePlayed = true;
            for (ServerPlayer p : nearbyPlayers(level, c, 130)) {
                p.playNotifySound(SoundEvents.PHANTOM_SWOOP, SoundSource.MASTER, 2.2f, 0.52f);
                p.playNotifySound(SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.MASTER, 1.8f, 0.38f);
            }
        }
        if (age >= WHISTLE_START && age < IMPACT_START) {
            double dropProgress = (age - WHISTLE_START) / (double) (IMPACT_START - WHISTLE_START);
            double by = c.getY() + 34.0 * (1.0 - dropProgress);
            level.sendParticles(ParticleTypes.SMOKE, c.getX() + 0.5, by, c.getZ() + 0.5, 6, 0.3, 0.6, 0.3, 0.02);
        }

        // Phase 4: Staggered carpet explosions (zero block damage!)
        if (age >= IMPACT_START && s.impactsDone < IMPACT_COUNT
                && (age - IMPACT_START) % IMPACT_INTERVAL == 0) {
            BlockPos hit = s.targets.get(s.impactsDone++);
            detonate(server, level, hit, s);
        }

        // Phase 5: Drifting smoke, ash, embers & final radio sign-off
        if (age >= IMPACT_START) {
            if (age % 4 == 0) {
                for (BlockPos hit : s.targets) {
                    if (RANDOM.nextBoolean()) {
                        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                                hit.getX() + 0.5, hit.getY() + 1.4, hit.getZ() + 0.5,
                                3, 1.8, 1.2, 1.8, 0.03);
                        level.sendParticles(ParticleTypes.LAVA,
                                hit.getX() + 0.5, hit.getY() + 0.8, hit.getZ() + 0.5,
                                3, 1.6, 0.5, 1.6, 0.04);
                        level.sendParticles(ParticleTypes.ASH,
                                hit.getX() + 0.5, hit.getY() + 2.5, hit.getZ() + 0.5,
                                8, 2.8, 1.6, 2.8, 0.02);
                    }
                }
            }
            if (age >= IMPACT_END + 10 && !s.reportSent) {
                s.reportSent = true;
                String doneMsg = "§6[104.2 FM] §aУдар завершён. §7Борт уходит на базу. Ликвидировано целей: §e" + s.killed.size() + "§7.";
                for (ServerPlayer p : nearbyPlayers(level, c, 140)) {
                    p.sendSystemMessage(Component.literal(doneMsg));
                }
            }
        }
        return age < AFTERMATH_END;
    }

    private static void detonate(MinecraftServer server, ServerLevel level, BlockPos pos, Strike s) {
        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + 0.5;
        double cz = pos.getZ() + 0.5;

        // Giant mushroom column + fire burst + shockwave dust ring
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, cx, cy + 0.8, cz, 3, 1.6, 0.8, 1.6, 0.0);
        level.sendParticles(ParticleTypes.FLAME, cx, cy + 0.8, cz, 45, 2.6, 2.2, 2.6, 0.12);
        level.sendParticles(ParticleTypes.LAVA, cx, cy + 1.0, cz, 20, 2.2, 1.2, 2.2, 0.16);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, cx, cy + 2.0, cz, 38, 2.5, 3.6, 2.5, 0.08);
        level.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, cx, cy + 4.5, cz, 14, 1.2, 2.8, 1.2, 0.05);
        for (int a = 0; a < 16; a++) {
            double ang = a * (Math.PI * 2.0 / 16.0);
            level.sendParticles(RING_SMOKE,
                    cx + Math.cos(ang) * 5.0, cy + 0.6, cz + Math.sin(ang) * 5.0,
                    2, 0.4, 0.2, 0.4, 0.02);
        }

        // Layered heavy thunderous boom
        level.playSound(null, pos, SoundEvents.GENERIC_EXPLODE, SoundSource.MASTER, 4.0f, 0.55f + RANDOM.nextFloat() * 0.25f);
        level.playSound(null, pos, SoundEvents.DRAGON_FIREBALL_EXPLODE, SoundSource.MASTER, 3.2f, 0.6f);
        level.playSound(null, pos, SoundEvents.WITHER_BREAK_BLOCK, SoundSource.MASTER, 2.6f, 0.45f);

        // Tactical AoE damage — devastates monsters, Black Dawn, and roaming bandits
        ServerPlayer caller = server.getPlayerList().getPlayer(s.callerId);
        var src = caller != null ? level.damageSources().explosion(null, caller) : level.damageSources().generic();
        AABB box = new AABB(pos).inflate(10.0, 6.0, 10.0);
        for (LivingEntity ent : level.getEntitiesOfClass(LivingEntity.class, box, LivingEntity::isAlive)) {
            double dist = Math.sqrt(ent.distanceToSqr(cx, cy, cz));
            if (dist > 10.0 || ZoneManager.isSafe(level, ent.blockPosition())) {
                continue;
            }
            if (ent instanceof ServerPlayer p) {
                if (p.isCreative() || p.isSpectator() || dist > 6.5) {
                    continue;
                }
                float playerDmg = (float) Math.max(4.0, 14.0 * (1.0 - dist / 6.5));
                p.hurt(src, playerDmg);
                pushAway(p, cx, cz, 0.7);
                continue;
            }
            boolean hostileTarget = ent instanceof Monster
                    || (ent instanceof Mob m && (FactionNpcs.faction(m) == Faction.BLACK_DAWN || m.getTags().contains("zw_roaming_bandit")));
            if (!hostileTarget) {
                continue;
            }
            float dmg = (float) (dist <= 5.0 ? 60.0 : 30.0 * (1.0 - (dist - 5.0) / 5.5) + 12.0);
            boolean wasAlive = ent.isAlive();
            ent.hurt(src, dmg);
            pushAway(ent, cx, cz, 1.1);
            if (wasAlive && !ent.isAlive()) {
                s.killed.add(ent.getUUID());
            }
        }
    }

    private static void spawnAircraft(Strike strike, double x, double y, double z) {
        float yaw = (float) Math.atan2(strike.dirX, strike.dirZ);
        if (aircraftType != null) {
            try {
                // The bundled SBW A-10 is a VehicleEntity, which has its own collision and weapon tick.
                // Only an AI-toggleable Mob can be used as a decorative stand-in.
                Entity candidate = aircraftType.create(strike.level);
                if (candidate instanceof Mob mob) {
                    mob.setNoAi(true);
                    mob.noPhysics = true;
                    if (addAircraft(strike, mob, x, y, z, -(float) Math.toDegrees(yaw))) {
                        return;
                    }
                }
            } catch (RuntimeException | LinkageError failure) {
                LogUtils.getLogger().warn("Using decorative flyby after the optional A-10 failed to initialize.", failure);
                aircraftType = null;
            }
        }
        part(strike, x, y, z, yaw, "gray_concrete", 0, 0, 0, 1.7f, 1.1f, 8.0f, 0);
        part(strike, x, y, z, yaw, "gray_concrete", 0, -0.1f, 4.1f, 1.05f, 0.75f, 1.8f, 0);
        part(strike, x, y, z, yaw, "blue_stained_glass", 0, 0.65f, 2.2f, 1.05f, 0.65f, 1.65f, 0);
        part(strike, x, y, z, yaw, "gray_concrete", 0, 0.08f, -3.1f, 5.0f, 0.24f, 1.25f, 0);
        for (int side : new int[]{-1, 1}) {
            part(strike, x, y, z, yaw, "gray_concrete", side * 3.8f, -0.12f, -0.25f, 6.4f, 0.25f, 2.1f, side * 0.30f);
            part(strike, x, y, z, yaw, "gray_concrete", side * 2.0f, 0.67f, -3.45f, 0.28f, 1.45f, 1.15f, 0);
            part(strike, x, y, z, yaw, "black_concrete", side * 1.25f, 0.55f, -2.5f, 0.9f, 0.82f, 2.2f, 0);
            part(strike, x, y, z, yaw, "shroomlight", side * 1.25f, 0.55f, -3.65f, 0.54f, 0.54f, 0.3f, 0);
        }
    }

    private static void part(Strike strike, double x, double y, double z, float yaw, String block,
                             float cx, float cy, float cz, float width, float height, float length, float sweep) {
        var display = EntityType.BLOCK_DISPLAY.create(strike.level);
        if (display == null) {
            return;
        }
        var position = new Vector3f(cx, cy, cz).rotateY(yaw);
        var rotation = new Quaternionf().rotationY(yaw + sweep);
        position.add(new Vector3f(-width / 2, -height / 2, -length / 2).rotate(rotation));
        var shape = new CompoundTag();
        shape.put("translation", floats(position.x, position.y, position.z));
        shape.put("left_rotation", floats(rotation.x, rotation.y, rotation.z, rotation.w));
        shape.put("scale", floats(width, height, length));
        shape.put("right_rotation", floats(0, 0, 0, 1));
        var state = new CompoundTag();
        state.putString("Name", "minecraft:" + block);
        var nbt = new CompoundTag();
        nbt.put("block_state", state);
        nbt.put("transformation", shape);
        nbt.putFloat("view_range", 4);
        nbt.putFloat("width", 20);
        nbt.putFloat("height", 4);
        display.load(nbt);
        addAircraft(strike, display, x, y, z, 0);
    }

    private static ListTag floats(float... components) {
        var list = new ListTag();
        for (float component : components) {
            list.add(FloatTag.valueOf(component));
        }
        return list;
    }

    private static boolean addAircraft(Strike strike, Entity entity, double x, double y, double z, float yaw) {
        entity.moveTo(x, y, z, yaw, 0);
        entity.setNoGravity(true);
        entity.setInvulnerable(true);
        entity.setSilent(true);
        entity.addTag(AIRCRAFT_TAG);
        if (strike.level.addFreshEntity(entity)) {
            strike.aircraft.add(entity);
            return true;
        }
        return false;
    }

    private static void discardAircraft(Strike strike) {
        strike.aircraft.forEach(Entity::discard);
        strike.aircraft.clear();
    }

    private static void pushAway(LivingEntity ent, double cx, double cz, double power) {
        double dx = ent.getX() - cx;
        double dz = ent.getZ() - cz;
        double len = Math.max(0.2, Math.hypot(dx, dz));
        ent.push(dx / len * power, 0.35, dz / len * power);
        ent.hurtMarked = true;
    }

    private static List<ServerPlayer> nearbyPlayers(ServerLevel level, BlockPos pos, double radius) {
        double r2 = radius * radius;
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : level.players()) {
            if (p.distanceToSqr(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5) <= r2) {
                out.add(p);
            }
        }
        return out;
    }

    private static void playSafeCustomSound(ServerLevel level, BlockPos pos, String id, float vol, float pitch) {
        SoundEvent se = SoundEvent.createVariableRangeEvent(ResourceLocation.parse(id));
        level.playSound(null, pos, se, SoundSource.MASTER, vol, pitch);
    }
}
