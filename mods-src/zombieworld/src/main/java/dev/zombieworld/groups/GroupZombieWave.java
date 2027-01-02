package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.zones.ZoneManager;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Scheduled zombie wave attacks aimed directly at a player group's HQ.
 * Only these waves notify defenders — ordinary roaming zombies never trigger base alarms.
 */
final class GroupZombieWave {
    private static final long MIN_COOLDOWN = 18 * 60 * 20L; // 18 min
    private static final long MAX_COOLDOWN = 25 * 60 * 20L; // 25 min
    private static final int WARNING_SECONDS = 40;
    private static final long WAVE_TTL = 6 * 60 * 20L;

    private GroupZombieWave() {}

    static boolean schedule(ServerLevel level, Group group, long now, int forcedTier) {
        if (group.headquarters == null || !level.isLoaded(group.headquarters)
                || !Groups.headquartersExists(group, level.getServer())
                || group.waveStarts > 0 || !group.waveMobs.isEmpty()) {
            return false;
        }
        if (forcedTier <= 0 && (now < group.waveAfter || !online(level, group)
                || IronDogs.isRaidActive(group)
                || (group.adminSite && ZoneManager.isSafe(level, group.headquarters)))) {
            return false;
        }
        BlockPos approach = pickApproach(level, group, level.random.nextDouble() * Math.PI * 2.0, 26, 38);
        if (approach == null) {
            group.waveAfter = now + 1200L;
            GroupData.get(level.getServer()).setDirty();
            return false;
        }
        int tier = forcedTier > 0 ? Math.min(3, forcedTier) : tierForRank(GroupCatalog.rank(group.xp));
        group.waveTier = tier;
        group.wavePos = approach;
        group.waveStarts = now + WARNING_SECONDS * 20L;
        group.alarmPos = approach;
        group.alarmUntil = now + (WARNING_SECONDS + 90) * 20L;
        GroupData.get(level.getServer()).setDirty();
        Groups.radio(level.getServer(), group, "wave_warning", "C" + tier, WARNING_SECONDS, approach.toShortString());
        return true;
    }

    static void tick(ServerLevel level, Group group, long now) {
        // Expire & despawn leftovers
        if (!group.waveMobs.isEmpty()) {
            if (now >= group.waveEnds) {
                for (UUID id : group.waveMobs) {
                    Entity entity = level.getEntity(id);
                    if (entity != null) entity.discard();
                }
                group.waveMobs.clear();
                GroupData.get(level.getServer()).setDirty();
                Groups.radio(level.getServer(), group, "wave_withdrew");
            } else if (now % 100L == 0 && group.headquarters != null) {
                // Keep zombies pushing toward the HQ gate
                for (UUID id : group.waveMobs) {
                    if (level.getEntity(id) instanceof Zombie z && z.isAlive() && z.getTarget() == null) {
                        z.getNavigation().moveTo(group.headquarters.getX() + 0.5,
                                group.headquarters.getY(), group.headquarters.getZ() + 0.5, 1.05);
                    }
                }
            }
        }
        if (group.waveStarts == 0) {
            if (group.waveAfter == 0) {
                group.waveAfter = now + nextCooldown(level);
                GroupData.get(level.getServer()).setDirty();
            } else if (now >= group.waveAfter) {
                schedule(level, group, now, 0);
            }
            return;
        }
        if (now < group.waveStarts) return;
        group.waveStarts = 0;
        group.waveAfter = now + nextCooldown(level);
        GroupData.get(level.getServer()).setDirty();
        if (!online(level, group) || !Groups.headquartersExists(group, level.getServer())) {
            Groups.radio(level.getServer(), group, "wave_withdrew");
            return;
        }
        deploy(level, group, now);
    }

    private static void deploy(ServerLevel level, Group group, long now) {
        int tier = Math.max(1, Math.min(3, group.waveTier));
        int total = switch (tier) {
            case 1 -> 8;
            case 2 -> 12;
            default -> 16;
        };
        int flanks = tier >= 3 ? 3 : 2;
        double baseAngle = level.random.nextDouble() * Math.PI * 2.0;
        group.waveEnds = now + WAVE_TTL;

        for (int f = 0; f < flanks; f++) {
            double ang = baseAngle + f * (Math.PI * 2.0 / flanks);
            BlockPos site = (f == 0 && group.wavePos != null && walkable(level, group.wavePos))
                    ? group.wavePos
                    : pickApproach(level, group, ang, 24, 38);
            if (site == null) continue;
            int quota = (total + flanks - 1 - f) / flanks;
            for (int i = 0; i < quota && group.waveMobs.size() < total; i++) {
                boolean heavy = (tier == 3 && i < 2) || (tier == 2 && i == 0) || (tier == 1 && f == 0 && i == 0);
                Zombie mob = spawnZombie(level, group, site, tier, heavy, i);
                if (mob != null) {
                    group.waveMobs.add(mob.getUUID());
                }
            }
        }
        if (!group.waveMobs.isEmpty()) {
            GroupHeadquarters.alarm(level, group, group.wavePos != null ? group.wavePos : group.headquarters, now);
            Groups.radio(level.getServer(), group, "wave_arrived", "C" + tier, group.waveMobs.size());
            GroupData.get(level.getServer()).setDirty();
        }
    }

    private static Zombie spawnZombie(ServerLevel level, Group group, BlockPos site, int tier, boolean heavy, int index) {
        Zombie z = (heavy || (tier >= 2 && level.random.nextInt(4) == 0))
                ? EntityType.HUSK.create(level)
                : EntityType.ZOMBIE.create(level);
        if (z == null) return null;
        int ox = (index % 3) - 1;
        int oz = (index / 3) - 1;
        BlockPos pos = site.offset(ox, 0, oz);
        if (!walkable(level, pos)) pos = site;

        z.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, level.random.nextFloat() * 360, 0);
        z.setPersistenceRequired();
        z.getPersistentData().putUUID("zw_wave_group", group.id);
        var follow = z.getAttribute(Attributes.FOLLOW_RANGE);
        if (follow != null) follow.setBaseValue(56.0);
        var hp = z.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) {
            double bonus = (tier - 1) * 6.0 + (heavy ? 14.0 : 0.0);
            hp.setBaseValue(hp.getBaseValue() + bonus);
            z.setHealth(z.getMaxHealth());
        }
        var spd = z.getAttribute(Attributes.MOVEMENT_SPEED);
        if (spd != null && tier >= 2) {
            spd.setBaseValue(spd.getBaseValue() + (tier == 3 ? 0.03 : 0.015));
        }
        if (heavy) {
            z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(tier == 3 ? Items.IRON_HELMET : Items.CHAINMAIL_HELMET));
            z.setItemSlot(EquipmentSlot.CHEST, new ItemStack(tier == 3 ? Items.IRON_CHESTPLATE : Items.CHAINMAIL_CHESTPLATE));
            z.setDropChance(EquipmentSlot.HEAD, 0.0F);
            z.setDropChance(EquipmentSlot.CHEST, 0.0F);
            z.setCustomName(Component.literal(tier == 3 ? "§cБронированный заражённый" : "§eУсиленный заражённый"));
        }
        if (!level.addFreshEntity(z)) return null;
        if (group.headquarters != null) {
            z.getNavigation().moveTo(group.headquarters.getX() + 0.5,
                    group.headquarters.getY(), group.headquarters.getZ() + 0.5, 1.05);
        }
        return z;
    }

    static void death(ServerLevel level, LivingEntity victim, Entity killer) {
        if (!victim.getPersistentData().hasUUID("zw_wave_group")) return;
        UUID groupId = victim.getPersistentData().getUUID("zw_wave_group");
        var data = GroupData.get(level.getServer());
        Group target = data.groups.get(groupId);
        if (target == null || !target.waveMobs.remove(victim.getUUID())) return;
        data.setDirty();
        if (target.waveMobs.isEmpty()) {
            int xp = switch (Math.max(1, Math.min(3, target.waveTier))) {
                case 1 -> 40;
                case 2 -> 65;
                default -> 95;
            };
            target.xp += xp;
            Groups.radio(level.getServer(), target, "wave_defeated", xp);
        }
    }

    private static boolean online(ServerLevel level, Group group) {
        return group.headquarters != null && level.isLoaded(group.headquarters)
                && group.members.stream().anyMatch(member -> {
                    var p = level.getServer().getPlayerList().getPlayer(member);
                    return p != null && !p.isSpectator();
                });
    }

    private static int tierForRank(int rank) {
        return rank >= 4 ? 3 : rank >= 2 ? 2 : 1;
    }

    private static long nextCooldown(ServerLevel level) {
        long span = MAX_COOLDOWN - MIN_COOLDOWN;
        return MIN_COOLDOWN + (long) (level.random.nextDouble() * span);
    }

    private static BlockPos pickApproach(ServerLevel level, Group group, double angle, int minR, int maxR) {
        BlockPos hq = group.headquarters;
        for (int attempt = 0; attempt < 24; attempt++) {
            double a = angle + (attempt * 0.22 - 0.11 * Math.min(attempt, 10));
            int r = minR + level.random.nextInt(Math.max(1, maxR - minR));
            BlockPos probe = hq.offset((int) Math.round(Math.cos(a) * r), 0, (int) Math.round(Math.sin(a) * r));
            if (!level.isLoaded(probe) || !level.getWorldBorder().isWithinBounds(probe)) continue;
            if (ZoneManager.isSafe(level, probe)) continue;
            for (int dy = 0; dy <= 6; dy++) {
                for (int s : new int[]{dy, -dy}) {
                    BlockPos feet = probe.offset(0, s, 0);
                    if (walkable(level, feet) && Groups.unclaimed(level, feet) && !ZoneManager.isSafe(level, feet)) {
                        return feet;
                    }
                }
            }
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, probe);
            if (Math.abs(top.getY() - hq.getY()) <= 14 && walkable(level, top)
                    && Groups.unclaimed(level, top) && !ZoneManager.isSafe(level, top)) {
                return top;
            }
        }
        return null;
    }

    private static boolean walkable(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }
}
