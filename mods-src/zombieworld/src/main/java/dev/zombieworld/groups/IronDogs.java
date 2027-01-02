package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.Weapon;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.zones.ZoneManager;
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
    private static final long COOLDOWN = 60 * 60 * 20;
    private static final long RAID_TTL = 6 * 60 * 20;
    private static final List<Weapon> LOADOUTS = List.of(Weapon.GLOCK_17, Weapon.M870, Weapon.UZI, Weapon.M16A1, Weapon.MP5A5);
    private static final String[] CALLSIGNS = {"Rivet", "Muzzle", "Anvil", "Chain", "Axle", "Slag"};

    static boolean schedule(ServerLevel level, Group group, long now, boolean manual) {
        if (group.headquarters == null || !level.isLoaded(group.headquarters)
                || !Groups.headquartersExists(group, level.getServer())
                || group.raidStarts > 0 || !group.raiders.isEmpty()
                || !manual && (now < group.raidAfter || !onDuty(level, group))) return false;
        BlockPos camp = locateCamp(level, group);
        if (camp == null) {
            group.raidAfter = now + 1200;
            GroupData.get(level.getServer()).setDirty();
            return false;
        }
        group.dogCamp = camp;
        group.lastDogs = camp;
        int seconds = group.profile == GroupCatalog.Profile.OUTPOST ? 90 : 60;
        group.raidStarts = now + seconds * 20L;
        GroupData.get(level.getServer()).setDirty();
        Groups.radio(level.getServer(), group, "dogs_warning", seconds, camp.toShortString());
        return true;
    }

    static void tick(ServerLevel level, Group group, long now) {
        if (!group.raiders.isEmpty() && now >= group.raidEnds) {
            for (UUID id : group.raiders) {
                var entity = level.getEntity(id);
                if (entity instanceof GroupRecruit raider && raider.raider()) raider.discard();
            }
            group.raiders.clear();
            GroupData.get(level.getServer()).setDirty();
            Groups.radio(level.getServer(), group, "dogs_withdrew");
        }
        if (group.raidStarts == 0) {
            if (group.raidAfter == 0) {
                group.raidAfter = now + COOLDOWN;
                GroupData.get(level.getServer()).setDirty();
            } else if (now >= group.raidAfter) {
                schedule(level, group, now, false);
            }
            return;
        }
        if (now < group.raidStarts) return;
        group.raidStarts = 0;
        group.raidAfter = now + COOLDOWN;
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
        group.raidEnds = now + RAID_TTL;
        BlockPos camp = group.dogCamp;
        if (walkable(level, camp) && Groups.unclaimed(level, camp)) level.setBlock(camp, Blocks.BLACK_BANNER.defaultBlockState(), 3);
        List<Weapon> weapons = LOADOUTS.stream().filter(RecruitGuns::available).toList();
        if (weapons.isEmpty()) return;
        int band = 4 + level.random.nextInt(3);
        for (BlockPos feet : BlockPos.withinManhattan(camp, 4, 1, 4)) {
            int index = group.raiders.size();
            if (index >= band || feet.equals(camp) || !walkable(level, feet) || !Groups.unclaimed(level, feet)
                    || ZoneManager.isSafe(level, feet)) continue;
            GroupRecruit raider = GroupEntities.RECRUIT.get().create(level);
            if (raider == null) break;
            raider.enlistRaider(group.id, index == band - 1 ? camp : group.headquarters, weapons.get(index % weapons.size()),
                    index, CALLSIGNS[index]);
            raider.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, level.random.nextFloat() * 360, 0);
            if (level.noCollision(raider) && level.addFreshEntity(raider)) group.raiders.add(raider.getUUID());
        }
        if (!group.raiders.isEmpty()) {
            GroupHeadquarters.alarm(level, group, camp, now);
            Groups.radio(level.getServer(), group, "dogs_arrived", group.raiders.size());
            GroupData.get(level.getServer()).setDirty();
        }
    }

    private static BlockPos locateCamp(ServerLevel level, Group group) {
        BlockPos hq = group.headquarters;
        if (group.dogCamp != null && level.isLoaded(group.dogCamp) && Groups.unclaimed(level, group.dogCamp)
                && !ZoneManager.isSafe(level, group.dogCamp) && hq.distSqr(group.dogCamp) <= 48 * 48
                && (walkable(level, group.dogCamp) || level.getBlockState(group.dogCamp).is(Blocks.BLACK_BANNER)))
            return group.dogCamp;
        for (int i = 0; i < 48; i++) {
            double angle = level.random.nextDouble() * Math.PI * 2;
            int radius = 31 + level.random.nextInt(13);
            BlockPos offset = hq.offset((int) (Math.cos(angle) * radius), 0, (int) (Math.sin(angle) * radius));
            if (!level.isLoaded(offset) || !level.getWorldBorder().isWithinBounds(offset) || ZoneManager.isSafe(level, offset)) continue;
            for (int dy = 0; dy <= 6; dy++) {
                for (int signed : new int[]{dy, -dy}) {
                    BlockPos feet = offset.offset(0, signed, 0);
                    if (walkable(level, feet) && Groups.unclaimed(level, feet)) return feet;
                }
            }
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, offset);
            if (Math.abs(top.getY() - hq.getY()) <= 14 && walkable(level, top) && Groups.unclaimed(level, top)) return top;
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
        data.setDirty();
        if (target.raiders.isEmpty() && GroupDiplomacy.groupOf(data, killer) != null
                && !GroupDiplomacy.IRON_DOGS.equals(GroupDiplomacy.groupOf(data, killer))) {
            target.xp += 90;
            Groups.radio(level.getServer(), target, "dogs_defeated", 90);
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
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_10")), 1 + level.random.nextInt(3)));
            add(event, RecruitGuns.ammunition(recruit.weapon(), 6 + level.random.nextInt(9)));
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
