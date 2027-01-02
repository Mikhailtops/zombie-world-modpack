package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.Armor;
import dev.zombieworld.groups.GroupCatalog.Weapon;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.groups.GroupData.Recruit;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

final class IronDogs {
    static final int HQ_ZONE_RADIUS = 24;
    static final int HQ_ZONE_HEIGHT = 12;

    private static final long LIGHT_MIN_COOLDOWN = 40 * 60 * 20L;  // 40–60 min: C1 or C2
    private static final long LIGHT_MAX_COOLDOWN = 60 * 60 * 20L;
    private static final long HEAVY_MIN_COOLDOWN = 80 * 60 * 20L;  // 80–140 min: C2 or C3
    private static final long HEAVY_MAX_COOLDOWN = 140 * 60 * 20L;
    private static final long RAID_MAX_TTL = 12 * 60 * 20L;      // 12 min hard despawn cap
    private static final int CAPTURE_LIMIT_TICKS = 5 * 60 * 20;  // 5 min unguarded -> overrun penalty
    private static final int FINAL_WARNING_TICKS = 60 * 20;      // 1 min left warning

    private static final List<Weapon> C1_WEAPONS = List.of(Weapon.GLOCK_17, Weapon.UZI, Weapon.M870, Weapon.MP5A5);
    private static final List<Weapon> C2_WEAPONS = List.of(Weapon.MP5A5, Weapon.M16A1, Weapon.AK47, Weapon.M870, Weapon.UZI);
    private static final List<Weapon> C3_WEAPONS = List.of(Weapon.AK47, Weapon.M4A1, Weapon.G36K, Weapon.AUG, Weapon.M870, Weapon.M16A1);

    private static final List<Armor> C1_ARMOR = List.of(Armor.LEATHER, Armor.RIOT);
    private static final List<Armor> C2_ARMOR = List.of(Armor.RIOT, Armor.DESERT, Armor.SWAT);
    private static final List<Armor> C3_ARMOR = List.of(Armor.SWAT, Armor.STEEL, Armor.HEAVY);

    private static final String[] CALLSIGNS = {"Rivet", "Muzzle", "Anvil", "Chain", "Axle", "Slag", "Crow", "Shale"};
    private static final String[] SNIPER_SIGNS = {"Vulture", "Owl"};

    static boolean isRaidActive(Group group) {
        return group.raidStarts > 0 || !group.raiders.isEmpty();
    }

    static boolean schedule(ServerLevel level, Group group, long now, boolean manual) {
        int tier = manual ? (level.random.nextBoolean() ? 1 : 2) : 0;
        return schedule(level, group, now, tier);
    }

    static boolean schedule(ServerLevel level, Group group, long now, int forcedTier) {
        if (group.headquarters == null || !level.isLoaded(group.headquarters)
                || !Groups.headquartersExists(group, level.getServer())
                || group.raidStarts > 0 || !group.raiders.isEmpty()) {
            return false;
        }
        if (forcedTier <= 0 && (!onDuty(level, group) || (group.adminSite && ZoneManager.isSafe(level, group.headquarters)))) {
            return false;
        }
        double angle = level.random.nextDouble() * Math.PI * 2.0;
        BlockPos camp = locateCamp(level, group, angle, 30, 42);
        if (camp == null) {
            return false;
        }
        int tier = Math.max(1, Math.min(3, forcedTier > 0 ? forcedTier : (level.random.nextBoolean() ? 1 : 2)));
        group.raidTier = tier;
        group.raidCaptureTicks = 0;
        group.raidFinalWarned = false;
        group.raidUnguardedWarned = false;
        group.dogCamp = camp;
        group.lastDogs = camp;
        int seconds = group.profile == GroupCatalog.Profile.OUTPOST ? 90 : 60;
        group.raidStarts = now + seconds * 20L;
        GroupData.get(level.getServer()).setDirty();
        Groups.radio(level.getServer(), group, "dogs_warning_tier", "C" + tier, seconds, camp.toShortString(), tier);
        return true;
    }

    /** Called once per second (every 20 ticks). */
    static void tick(ServerLevel level, Group group, long now) {
        if (!group.raiders.isEmpty()) {
            group.raiders.removeIf(id -> {
                Entity e = level.getEntity(id);
                return e != null && !e.isAlive();
            });
            if (group.raiders.isEmpty()) {
                group.mortarsLeft = 0;
                group.raidCaptureTicks = 0;
                group.raidFinalWarned = false;
                group.raidUnguardedWarned = false;
                GroupData.get(level.getServer()).setDirty();
            } else if (now >= group.raidEnds) {
                clearRaiders(level, group);
                Groups.radio(level.getServer(), group, "dogs_withdrew");
            } else if (onDuty(level, group)) {
                if (defenderInHqZone(level, group)) {
                    // Holding the HQ zone pauses capture cleanly.
                    group.raidUnguardedWarned = false;
                } else {
                    group.raidCaptureTicks += 20;
                    int leftTicks = Math.max(0, CAPTURE_LIMIT_TICKS - group.raidCaptureTicks);
                    if (!group.raidUnguardedWarned) {
                        group.raidUnguardedWarned = true;
                        Groups.radio(level.getServer(), group, "dogs_unguarded", Math.max(1, leftTicks / 20), HQ_ZONE_RADIUS);
                    }
                    if (!group.raidFinalWarned && leftTicks <= FINAL_WARNING_TICKS && leftTicks > 0) {
                        group.raidFinalWarned = true;
                        Groups.radio(level.getServer(), group, "dogs_final_warning", Math.max(1, leftTicks / 20), group.raiders.size());
                    }
                    GroupData.get(level.getServer()).setDirty();
                    if (group.raidCaptureTicks >= CAPTURE_LIMIT_TICKS) {
                        applyOverrunPenalty(level, group);
                        return;
                    }
                }
            }
        }

        // Dual independent schedules: 40–60 min (C1/C2) and 80–140 min (C2/C3)
        if (group.raidStarts == 0) {
            var data = GroupData.get(level.getServer());
            if (group.raidAfter == 0) {
                group.raidAfter = now + nextLightCooldown(level);
                data.setDirty();
            }
            if (group.heavyRaidAfter == 0) {
                group.heavyRaidAfter = now + nextHeavyCooldown(level);
                data.setDirty();
            }
            if (!group.raiders.isEmpty()) {
                return;
            }
            if (now >= group.heavyRaidAfter) {
                int heavyTier = level.random.nextBoolean() ? 2 : 3;
                if (schedule(level, group, now, heavyTier)) {
                    group.heavyRaidAfter = now + nextHeavyCooldown(level);
                    if (group.raidAfter < now + 12000L) group.raidAfter = now + nextLightCooldown(level);
                } else {
                    group.heavyRaidAfter = now + 2400L;
                }
                data.setDirty();
            } else if (now >= group.raidAfter) {
                int lightTier = level.random.nextBoolean() ? 1 : 2;
                if (schedule(level, group, now, lightTier)) {
                    group.raidAfter = now + nextLightCooldown(level);
                } else {
                    group.raidAfter = now + 2400L;
                }
                data.setDirty();
            }
            return;
        }

        if (now < group.raidStarts) return;
        group.raidStarts = 0;
        GroupData.get(level.getServer()).setDirty();
        if (!onDuty(level, group) || group.dogCamp == null || !level.isLoaded(group.dogCamp)
                || !Groups.headquartersExists(group, level.getServer())) {
            Groups.radio(level.getServer(), group, "dogs_withdrew");
            return;
        }
        deploy(level, group, now);
    }

    private static long nextLightCooldown(ServerLevel level) {
        return LIGHT_MIN_COOLDOWN + (long) (level.random.nextDouble() * (LIGHT_MAX_COOLDOWN - LIGHT_MIN_COOLDOWN));
    }

    private static long nextHeavyCooldown(ServerLevel level) {
        return HEAVY_MIN_COOLDOWN + (long) (level.random.nextDouble() * (HEAVY_MAX_COOLDOWN - HEAVY_MIN_COOLDOWN));
    }

    private static boolean defenderInHqZone(ServerLevel level, Group group) {
        if (group.headquarters == null) return false;
        BlockPos hq = group.headquarters;
        int r2 = HQ_ZONE_RADIUS * HQ_ZONE_RADIUS;
        for (UUID member : group.members) {
            ServerPlayer p = level.getServer().getPlayerList().getPlayer(member);
            if (p == null || p.serverLevel() != level || !p.isAlive() || p.isSpectator()) continue;
            int dx = p.getBlockX() - hq.getX();
            int dz = p.getBlockZ() - hq.getZ();
            int dy = Math.abs(p.getBlockY() - hq.getY());
            if (dy <= HQ_ZONE_HEIGHT && (dx * dx + dz * dz) <= r2) {
                return true;
            }
        }
        return false;
    }

    private static void clearRaiders(ServerLevel level, Group group) {
        for (UUID id : group.raiders) {
            Entity entity = level.getEntity(id);
            if (entity instanceof GroupRecruit raider && raider.raider()) raider.discard();
        }
        group.raiders.clear();
        group.mortarsLeft = 0;
        group.raidCaptureTicks = 0;
        group.raidFinalWarned = false;
        group.raidUnguardedWarned = false;
        GroupData.get(level.getServer()).setDirty();
    }

    /**
     * HQ overrun penalty: group stays ALIVE, loses 70% treasury, XP resets to 0,
     * and every recruit except 1 survivor is killed/removed.
     */
    private static void applyOverrunPenalty(ServerLevel level, Group group) {
        clearRaiders(level, group);

        long lost = (group.treasury * 70L) / 100L;
        group.treasury = Math.max(0L, group.treasury - lost);
        group.xp = 0;

        int killed = 0;
        if (group.recruits.size() > 1) {
            List<UUID> ids = new ArrayList<>(group.recruits.keySet());
            // Keep the very first recruit alive as the lone survivor
            UUID survivor = ids.get(0);
            for (int i = 1; i < ids.size(); i++) {
                UUID rid = ids.get(i);
                Recruit recruit = group.recruits.remove(rid);
                if (recruit != null) {
                    killed++;
                    GroupRecruit mob = Groups.loaded(level, recruit);
                    if (mob != null) mob.discard();
                }
            }
            Recruit kept = group.recruits.get(survivor);
            if (kept != null) {
                kept.order = GroupCatalog.Order.HOME;
                kept.operation = null;
                kept.expedition = null;
                kept.missing = false;
            }
        }

        GroupData.get(level.getServer()).setDirty();
        Groups.radio(level.getServer(), group, "dogs_overrun", group.name, lost, killed, group.recruits.size());
        for (UUID member : group.members) {
            ServerPlayer online = level.getServer().getPlayerList().getPlayer(member);
            if (online != null) {
                Groups.sync(online, false);
            }
        }
    }

    private static boolean onDuty(ServerLevel level, Group group) {
        return group.headquarters != null && level.isLoaded(group.headquarters)
                && group.members.stream().anyMatch(member -> {
                    var player = level.getServer().getPlayerList().getPlayer(member);
                    return player != null && !player.isSpectator();
                });
    }

    private static void deploy(ServerLevel level, Group group, long now) {
        int tier = Math.max(1, Math.min(3, group.raidTier));
        int assaultCount = switch (tier) {
            case 1 -> 4;
            case 2 -> 5;
            default -> 6;
        };
        int sniperCount = switch (tier) {
            case 1 -> 0;
            case 2 -> 1;
            default -> 2;
        };
        int flanks = tier == 3 ? 3 : 2;
        int hp = switch (tier) {
            case 1 -> 24;
            case 2 -> 30;
            default -> 38;
        };
        List<Weapon> pool = (tier == 3 ? C3_WEAPONS : tier == 2 ? C2_WEAPONS : C1_WEAPONS)
                .stream().filter(RecruitGuns::available).toList();
        if (pool.isEmpty()) return;
        List<Armor> armors = tier == 3 ? C3_ARMOR : tier == 2 ? C2_ARMOR : C1_ARMOR;

        group.raidEnds = now + RAID_MAX_TTL;
        group.raidCaptureTicks = 0;
        group.raidFinalWarned = false;
        group.raidUnguardedWarned = false;
        BlockPos primary = group.dogCamp;
        if (walkable(level, primary) && Groups.unclaimed(level, primary)) {
            level.setBlock(primary, Blocks.BLACK_BANNER.defaultBlockState(), 3);
        }

        List<BlockPos> camps = new ArrayList<>();
        camps.add(primary);
        double baseAngle = Math.atan2(primary.getZ() - group.headquarters.getZ(), primary.getX() - group.headquarters.getX());
        for (int f = 1; f < flanks; f++) {
            double ang = baseAngle + f * (Math.PI * 2.0 / flanks);
            BlockPos flank = locateCamp(level, group, ang, 30, 44);
            if (flank != null) camps.add(flank);
        }

        int spawned = 0;
        for (int i = 0; i < assaultCount; i++) {
            BlockPos camp = camps.get(i % camps.size());
            BlockPos feet = findFreeFeet(level, camp, i);
            if (feet == null) continue;
            GroupRecruit raider = GroupEntities.RECRUIT.get().create(level);
            if (raider == null) break;
            Weapon w = pool.get(i % pool.size());
            Armor a = armors.get(i % armors.size());
            BlockPos anchor = (i == assaultCount - 1 && tier == 1) ? camp : group.headquarters;
            raider.enlistRaider(group.id, anchor, a, w, hp, i, CALLSIGNS[i % CALLSIGNS.length]);
            raider.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, level.random.nextFloat() * 360, 0);
            if (level.noCollision(raider) && level.addFreshEntity(raider)) {
                group.raiders.add(raider.getUUID());
                spawned++;
            }
        }

        if (sniperCount > 0 && RecruitGuns.available(Weapon.M700)) {
            for (int s = 0; s < sniperCount; s++) {
                double ang = baseAngle + (s == 0 ? 0.95 : -0.95);
                BlockPos perch = locateCamp(level, group, ang, 40, 52);
                if (perch == null) perch = camps.get(s % camps.size());
                BlockPos feet = findFreeFeet(level, perch, s);
                if (feet == null) continue;
                GroupRecruit sniper = GroupEntities.RECRUIT.get().create(level);
                if (sniper == null) break;
                Armor a = armors.get(armors.size() - 1);
                sniper.enlistRaider(group.id, feet, a, Weapon.M700, Math.max(22, hp - 4), 6 + s, SNIPER_SIGNS[s % SNIPER_SIGNS.length]);
                sniper.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, level.random.nextFloat() * 360, 0);
                if (level.noCollision(sniper) && level.addFreshEntity(sniper)) {
                    group.raiders.add(sniper.getUUID());
                    spawned++;
                }
            }
        }

        if (spawned > 0) {
            GroupMortar.startBarrage(group, now, tier);
            GroupHeadquarters.alarm(level, group, primary, now);
            Groups.radio(level.getServer(), group, "dogs_arrived_tier", "C" + tier, spawned, sniperCount, tier, HQ_ZONE_RADIUS);
            GroupData.get(level.getServer()).setDirty();
        }
    }

    private static BlockPos findFreeFeet(ServerLevel level, BlockPos center, int seed) {
        int i = 0;
        for (BlockPos feet : BlockPos.withinManhattan(center, 4, 1, 4)) {
            if (feet.equals(center) || !walkable(level, feet) || !Groups.unclaimed(level, feet)
                    || ZoneManager.isSafe(level, feet)) continue;
            if (i++ >= (seed % 3)) return feet.immutable();
        }
        return walkable(level, center) && Groups.unclaimed(level, center) && !ZoneManager.isSafe(level, center)
                ? center.immutable() : null;
    }

    private static BlockPos locateCamp(ServerLevel level, Group group, double baseAngle, int minR, int maxR) {
        BlockPos hq = group.headquarters;
        for (int i = 0; i < 36; i++) {
            double angle = baseAngle + (i == 0 ? 0 : (level.random.nextDouble() - 0.5) * 1.1);
            int radius = minR + level.random.nextInt(Math.max(1, maxR - minR + 1));
            BlockPos offset = hq.offset((int) Math.round(Math.cos(angle) * radius), 0, (int) Math.round(Math.sin(angle) * radius));
            if (!level.isLoaded(offset) || !level.getWorldBorder().isWithinBounds(offset) || ZoneManager.isSafe(level, offset)) continue;
            for (int dy = 0; dy <= 6; dy++) {
                for (int signed : new int[]{dy, -dy}) {
                    BlockPos feet = offset.offset(0, signed, 0);
                    if (walkable(level, feet) && Groups.unclaimed(level, feet) && !ZoneManager.isSafe(level, feet)) return feet;
                }
            }
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, offset);
            if (Math.abs(top.getY() - hq.getY()) <= 16 && walkable(level, top)
                    && Groups.unclaimed(level, top) && !ZoneManager.isSafe(level, top)) return top;
        }
        return null;
    }

    private static boolean walkable(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    static void death(ServerLevel level, GroupRecruit recruit, Entity killer) {
        var data = GroupData.get(level.getServer());
        Group target = data.groups.get(recruit.raidTarget());
        if (target == null || !target.raiders.remove(recruit.getUUID())) return;
        if (target.raiders.isEmpty()) {
            target.mortarsLeft = 0;
            target.raidCaptureTicks = 0;
            target.raidFinalWarned = false;
            target.raidUnguardedWarned = false;
        }
        data.setDirty();
        if (target.raiders.isEmpty() && GroupDiplomacy.groupOf(data, killer) != null
                && !GroupDiplomacy.IRON_DOGS.equals(GroupDiplomacy.groupOf(data, killer))) {
            int xp = switch (Math.max(1, Math.min(3, target.raidTier))) {
                case 1 -> 90;
                case 2 -> 140;
                default -> 200;
            };
            target.xp += xp;
            Groups.radio(level.getServer(), target, "dogs_defeated", xp);
        }
    }

    static void drops(net.minecraftforge.event.entity.living.LivingDropsEvent event) {
        if (!(event.getEntity() instanceof GroupRecruit recruit) || !(recruit.level() instanceof ServerLevel level)) return;
        var data = GroupData.get(level.getServer());
        UUID killer = GroupDiplomacy.groupOf(data, event.getSource().getEntity());
        if (!recruit.raider() && GroupDiplomacy.relation(data, killer, recruit.groupId(),
                Groups.clock(level.getServer())) != GroupCatalog.Relation.WAR) return;
        add(event, new ItemStack(ModItems.GROUP_DOGTAG.get()));
        if (recruit.raider()) {
            add(event, new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_10")), 1 + level.random.nextInt(4)));
            add(event, RecruitGuns.ammunition(recruit.weapon(), 6 + level.random.nextInt(10)));
            if (level.random.nextBoolean()) add(event, new ItemStack(Items.IRON_NUGGET, 3));
        }
    }

    private static void add(net.minecraftforge.event.entity.living.LivingDropsEvent event, ItemStack stack) {
        if (stack.isEmpty()) return;
        var mob = event.getEntity();
        event.getDrops().add(new net.minecraft.world.entity.item.ItemEntity(mob.level(), mob.getX(), mob.getY(), mob.getZ(), stack));
    }

    private IronDogs() {}
}
