package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Non-destructive cinematic mortar barrage fired during Iron Dogs raids.
 * C1 = 1 shell, C2 = 2 shells, C3 = 3 shells. Never breaks blocks or drops.
 */
final class GroupMortar {
    private static final int FLIGHT_TICKS = 60;      // 3.0s whistle + warning
    private static final long SHOT_INTERVAL = 140L;  // 7.0s between shells
    private static final double BLAST_RADIUS = 6.0;
    private static final float MAX_DAMAGE = 10.0F;

    private static final class Shell {
        final ResourceKey<Level> dimension;
        final UUID groupId;
        final BlockPos origin;
        final BlockPos impact;
        final int shotNumber;
        final int totalShots;
        int ticks;

        Shell(ResourceKey<Level> dimension, UUID groupId, BlockPos origin, BlockPos impact,
              int shotNumber, int totalShots) {
            this.dimension = dimension;
            this.groupId = groupId;
            this.origin = origin;
            this.impact = impact;
            this.shotNumber = shotNumber;
            this.totalShots = totalShots;
        }
    }

    private static final List<Shell> IN_FLIGHT = new ArrayList<>();

    private GroupMortar() {}

    static void startBarrage(Group group, long now, int tier) {
        int shells = Math.max(1, Math.min(3, tier));
        group.mortarsLeft = shells;
        group.nextMortarTick = now + 40L; // first shot 2s after raid arrival
    }

    static void tickGroup(ServerLevel level, Group group, long now) {
        if (group.mortarsLeft <= 0 || now < group.nextMortarTick) {
            return;
        }
        if (group.headquarters == null || group.raiders.isEmpty()) {
            group.mortarsLeft = 0;
            return;
        }
        int total = Math.max(1, Math.min(3, group.raidTier));
        int shotNumber = total - group.mortarsLeft + 1;
        group.mortarsLeft--;
        group.nextMortarTick = now + SHOT_INTERVAL;
        GroupData.get(level.getServer()).setDirty();

        BlockPos impact = pickImpact(level, group);
        if (impact == null) {
            return;
        }
        BlockPos origin = group.dogCamp != null ? group.dogCamp : group.headquarters.offset(34, 0, 0);
        IN_FLIGHT.add(new Shell(level.dimension(), group.id, origin, impact, shotNumber, total));
        level.playSound(null, origin, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.HOSTILE, 2.5F, 0.45F);
        level.playSound(null, impact, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.HOSTILE, 1.3F, 0.55F);
        Groups.radio(level.getServer(), group, "mortar_incoming", shotNumber, total, impact.toShortString());
    }

    /** Called every server tick to draw falling shells and detonate cleanly. */
    static void tickShells(MinecraftServer server) {
        if (IN_FLIGHT.isEmpty()) {
            return;
        }
        Iterator<Shell> it = IN_FLIGHT.iterator();
        while (it.hasNext()) {
            Shell s = it.next();
            ServerLevel level = server.getLevel(s.dimension);
            if (level == null) {
                it.remove();
                continue;
            }
            s.ticks++;
            double t = s.ticks / (double) FLIGHT_TICKS;
            double ix = s.impact.getX() + 0.5;
            double iy = s.impact.getY() + 0.1;
            double iz = s.impact.getZ() + 0.5;

            // High parabolic shell arc + ground target flare indicator
            double ox = s.origin.getX() + 0.5;
            double oz = s.origin.getZ() + 0.5;
            double sx = ox + (ix - ox) * t;
            double sz = oz + (iz - oz) * t;
            double peak = Math.max(s.origin.getY(), s.impact.getY()) + 48.0;
            double sy = s.impact.getY() + (1.0 - Math.pow(t * 2.0 - 1.0, 2.0)) * (peak - s.impact.getY());

            if (s.ticks % 2 == 0) {
                level.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, sx, sy, sz, 1, 0.08, 0.08, 0.08, 0.01);
                level.sendParticles(ParticleTypes.FLAME, sx, sy, sz, 2, 0.1, 0.1, 0.1, 0.01);
                // Ground warning smoke ring
                double r = Math.max(0.8, 3.2 * (1.0 - t));
                for (int i = 0; i < 6; i++) {
                    double ang = s.ticks * 0.28 + i * (Math.PI / 3.0);
                    level.sendParticles(ParticleTypes.SMOKE,
                            ix + Math.cos(ang) * r, iy + 0.15, iz + Math.sin(ang) * r,
                            1, 0.05, 0.05, 0.05, 0.0);
                }
            }
            // Falling whistle in the final 1.2s
            if (s.ticks == FLIGHT_TICKS - 24) {
                level.playSound(null, s.impact, SoundEvents.ELYTRA_FLYING, SoundSource.HOSTILE, 2.2F, 0.48F);
            }
            if (s.ticks >= FLIGHT_TICKS) {
                detonate(level, s);
                it.remove();
            }
        }
    }

    static void clear() {
        IN_FLIGHT.clear();
    }

    private static void detonate(ServerLevel level, Shell s) {
        double cx = s.impact.getX() + 0.5;
        double cy = s.impact.getY() + 0.5;
        double cz = s.impact.getZ() + 0.5;

        // Purely cinematic burst: ZERO block interaction, NEVER breaks blocks or drops!
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, cx, cy, cz, 2, 0.6, 0.3, 0.6, 0.0);
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, cx, cy + 0.8, cz, 26, 2.2, 1.4, 2.2, 0.06);
        level.sendParticles(ParticleTypes.FLAME, cx, cy + 0.4, cz, 20, 1.8, 0.8, 1.8, 0.12);
        level.sendParticles(ParticleTypes.LAVA, cx, cy + 0.5, cz, 12, 1.6, 0.8, 1.6, 0.08);
        level.playSound(null, s.impact, SoundEvents.GENERIC_EXPLODE, SoundSource.HOSTILE, 3.0F, 0.58F);
        level.playSound(null, s.impact, SoundEvents.IRON_GOLEM_DEATH, SoundSource.HOSTILE, 1.4F, 0.42F);

        AABB area = new AABB(cx - BLAST_RADIUS, cy - 3.5, cz - BLAST_RADIUS,
                cx + BLAST_RADIUS, cy + 4.5, cz + BLAST_RADIUS);
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area, LivingEntity::isAlive)) {
            if (target instanceof Player p && (p.isCreative() || p.isSpectator())) continue;
            if (ZoneManager.isSafe(level, target.blockPosition())) continue;
            double dist = Math.sqrt(target.distanceToSqr(cx, cy, cz));
            if (dist > BLAST_RADIUS) continue;
            double falloff = 1.0 - (dist / BLAST_RADIUS);
            float dmg = (float) (MAX_DAMAGE * falloff);
            if (dmg >= 0.5F) {
                target.hurt(level.damageSources().explosion(null, null), dmg);
            }
            Vec3 push = target.position().subtract(cx, cy, cz);
            if (push.lengthSqr() < 0.01) push = new Vec3(0, 1, 0);
            push = push.normalize().scale(0.55 * falloff);
            target.push(push.x, 0.25 * falloff, push.z);
            target.hurtMarked = true;
        }
    }

    private static BlockPos pickImpact(ServerLevel level, Group group) {
        BlockPos anchor = group.headquarters;
        // Aim dramatically in the direction of an active defender near the HQ, offset 8–16 blocks away.
        List<ServerPlayer> defenders = new ArrayList<>();
        for (UUID member : group.members) {
            ServerPlayer p = level.getServer().getPlayerList().getPlayer(member);
            if (p != null && p.serverLevel() == level && p.isAlive() && !p.isSpectator()
                    && p.blockPosition().distSqr(group.headquarters) <= 48 * 48) {
                defenders.add(p);
            }
        }
        if (!defenders.isEmpty()) {
            anchor = defenders.get(level.random.nextInt(defenders.size())).blockPosition();
        }
        for (int i = 0; i < 16; i++) {
            double ang = level.random.nextDouble() * Math.PI * 2.0;
            double dist = 8.0 + level.random.nextDouble() * 8.0; // offset so it feels fair & dramatic
            int x = anchor.getX() + (int) Math.round(Math.cos(ang) * dist);
            int z = anchor.getZ() + (int) Math.round(Math.sin(ang) * dist);
            BlockPos probe = new BlockPos(x, anchor.getY(), z);
            if (!level.isLoaded(probe) || !level.getWorldBorder().isWithinBounds(probe)) continue;
            if (ZoneManager.isSafe(level, probe)) continue;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (Math.abs(y - anchor.getY()) > 16) y = anchor.getY();
            return new BlockPos(x, y, z);
        }
        // Fallback when HQ is inside SAFE (e.g. admin base): land cinematically on the outskirts with zero damage inside SAFE.
        double ang = level.random.nextDouble() * Math.PI * 2.0;
        int fx = anchor.getX() + (int) Math.round(Math.cos(ang) * 14.0);
        int fz = anchor.getZ() + (int) Math.round(Math.sin(ang) * 14.0);
        int fy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, fx, fz);
        return new BlockPos(fx, Math.abs(fy - anchor.getY()) > 16 ? anchor.getY() : fy, fz);
    }
}
