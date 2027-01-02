package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.Armor;
import dev.zombieworld.groups.GroupCatalog.Weapon;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

final class IronDogs {
    private static final long MIN_COOLDOWN = 25 * 60 * 20L; // 25 min
    private static final long MAX_COOLDOWN = 35 * 60 * 20L; // 35 min
    private static final long RAID_TTL = 7 * 60 * 20L;

    private static final List<Weapon> C1_WEAPONS = List.of(Weapon.GLOCK_17, Weapon.UZI, Weapon.M870, Weapon.MP5A5);
    private static final List<Weapon> C2_WEAPONS = List.of(Weapon.MP5A5, Weapon.M16A1, Weapon.AK47, Weapon.M870, Weapon.UZI);
    private static final List<Weapon> C3_WEAPONS = List.of(Weapon.AK47, Weapon.M4A1, Weapon.G36K, Weapon.AUG, Weapon.M870, Weapon.M16A1);

    private static final List<Armor> C1_ARMOR = List.of(Armor.LEATHER, Armor.RIOT);
    private static final List<Armor> C2_ARMOR = List.of(Armor.RIOT, Armor.DESERT, Armor.SWAT);
    private static final List<Armor> C3_ARMOR = List.of(Armor.SWAT, Armor.STEEL, Armor.HEAVY);

    private static final String[] CALLSIGNS = {"Rivet", "Muzzle", "Anvil", "Chain", "Axle", "Slag", "Crow", "Shale"};
    private static final String[] SNIPER_SIGNS = {"Vulture", "Owl"};

    static boolean schedule(ServerLevel level, Group group, long now, boolean manual) {
        return schedule(level, group, now, manual ? tierForRank(GroupCatalog.rank(group.xp)) : 0);
    }

    static boolean schedule(ServerLevel level, Group group, long now, int forcedTier) {
        if (group.headquarters == null || !level.isLoaded(group.headquarters)
                || !Groups.headquartersExists(group, level.getServer())
                || group.raidStarts > 0 || !group.raiders.isEmpty()) {
            return false;
        }
        if (forcedTier <= 0 && (now < group.raidAfter || !onDuty(level, group))) {
            return false;
        }
        double angle = level.random.nextDouble() * Math.PI * 2.0;
        BlockPos camp = locateCamp(level, group, angle, 30, 42);
        if (camp == null) {
            group.raidAfter = now + 1200L;
            GroupData.get(level.getServer()).setDirty();
            return false;
        }
        int tier = forcedTier > 0 ? Math.max(1, Math.min(3, forcedTier)) : tierForRank(GroupCatalog.rank(group.xp));
        group.raidTier = tier;
        group.dogCamp = camp;
        group.lastDogs = camp;
        int seconds = group.profile == GroupCatalog.Profile.OUTPOST ? 90 : 60;
        group.raidStarts = now + seconds * 20L;
        GroupData.get(level.getServer()).setDirty();
        Groups.radio(level.getServer(), group, "dogs_warning_tier", "C" + tier, seconds, camp.toShortString(), tier);
        return true;
    }

    static void tick(ServerLevel level, Group group, long now) {
        if (!group.raiders.isEmpty() && now >= group.raidEnds) {
            for (UUID id : group.raiders) {
                var entity = level.getEntity(id);
                if (entity instanceof GroupRecruit raider && raider.raider()) raider.discard();
            }
            group.raiders.clear();
            group.mortarsLeft = 0;
            GroupData.get(level.getServer()).setDirty();
            Groups.radio(level.getServer(), group, "dogs_withdrew");
        }
        if (group.raidStarts == 0) {
            if (group.raidAfter == 0) {
                group.raidAfter = now + nextCooldown(level);
                GroupData.get(level.getServer()).setDirty();
            } else if (now >= group.raidAfter) {
                schedule(level, group, now, 0);
            }
            return;
        }
        if (now < group.raidStarts) return;
        group.raidStarts = 0;
        group.raidAfter = now + nextCooldown(level);
        GroupData.get(level.getServer()).setDirty();
        if (!onDuty(level, group) || group.dogCamp == null || !level.isLoaded(group.dogCamp)
                || !Groups.headquartersExists(group, level.getServer())) {
            Groups.radio(level.getServer(), group, "dogs_withdrew");
            return;
        }
        deploy(level, group, now);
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

        group.raidEnds = now + RAID_TTL;
        BlockPos primary = group.dogCamp;
        if (walkable(level, primary) && Groups.unclaimed(level, primary)) {
            level.setBlock(primary, Blocks.BLACK_BANNER.defaultBlockState(), 3);
        }

        // Surround HQ from 2–3 distinct flanks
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
            // One rear guard holds the primary camp; the rest converge on the HQ from their flanks.
            BlockPos anchor = (i == assaultCount - 1 && tier == 1) ? camp : group.headquarters;
            raider.enlistRaider(group.id, anchor, a, w, hp, i, CALLSIGNS[i % CALLSIGNS.length]);
            raider.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, level.random.nextFloat() * 360, 0);
            if (level.noCollision(raider) && level.addFreshEntity(raider)) {
                group.raiders.add(raider.getUUID());
                spawned++;
            }
        }

        // Spawn overwatch snipers holding flanking perches (40–52 blocks)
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
            Groups.radio(level.getServer(), group, "dogs_arrived_tier", "C" + tier, spawned, sniperCount, tier);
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

    private static int tierForRank(int rank) {
        return rank >= 4 ? 3 : rank >= 2 ? 2 : 1;
    }

    private static long nextCooldown(ServerLevel level) {
        long span = MAX_COOLDOWN - MIN_COOLDOWN;
        return MIN_COOLDOWN + (long) (level.random.nextDouble() * span);
    }

    private static boolean walkable(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    static void death(ServerLevel level, GroupRecruit recruit, Entity killer) {
        var data = GroupData.get(level.getServer());
        Group target = data.groups.get(recruit.raidTarget());
        if (target == null || !target.raiders.remove(recruit.getUUID())) return;
        if (target.raiders.isEmpty()) target.mortarsLeft = 0;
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
