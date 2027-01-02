package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.groups.GroupData.Recruit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

final class GroupOperations {
    private static final long COOLDOWN = 20 * 60 * 20;
    private static final long DELAY = 1800;

    static boolean enabled(Group group, Operation operation) {
        return switch (operation) {
            case PARTS -> group.profile == Profile.WORKSHOP;
            case SOS -> group.profile == Profile.RADIO_NODE;
            case DEFENSE -> group.profile == Profile.OUTPOST;
            default -> true;
        };
    }

    static void send(ServerPlayer owner, Group group, UUID id, Operation operation, int escorts) {
        if (!Groups.owns(owner, group) || !Groups.nearTerminal(owner, group)) {
            Groups.tell(owner, "need_terminal");
            return;
        }
        long now = Groups.clock(owner.server);
        Recruit leader = group.recruits.get(id);
        GroupRecruit scout = ready(owner.serverLevel(), group, leader);
        if (escorts < 0 || escorts > 2 || !enabled(group, operation)
                || group.report != null || group.nextDispatch > now || scout == null || leader.role != operation.role
                || group.recruits.values().stream().anyMatch(unit -> unit.operation != null)) {
            Groups.tell(owner, "dispatch_blocked");
            return;
        }
        var support = new ArrayList<Recruit>();
        for (Recruit recruit : group.recruits.values()) {
            if (support.size() == escorts) break;
            if (recruit.role == Role.MEMBER && ready(owner.serverLevel(), group, recruit) != null) support.add(recruit);
        }
        if (support.size() != escorts) { Groups.tell(owner, "need_escorts"); return; }

        var position = group.headquarters;
        double bearing = (group.id.hashCode() + group.reports * 131) * 0.07;
        int distance = 120 + Math.floorMod(group.id.hashCode() + group.reports * 23, 120);
        leader.operationPoint = position.offset((int) (Math.cos(bearing) * distance), 0, (int) (Math.sin(bearing) * distance));
        leader.returns = now + operation.minutes * 1200L;
        leader.operation = operation;
        leader.escorts = escorts;
        leader.missing = false;
        depart(leader, scout);
        for (Recruit unit : support) {
            unit.expedition = leader.id;
            depart(unit, Groups.loaded(owner.serverLevel(), unit));
        }
        group.nextDispatch = now + COOLDOWN;
        GroupData.get(owner.server).setDirty();
        Groups.radio(owner.server, group, "departed_team", Groups.callsign(group, leader),
                Component.translatable(GroupCatalog.key(operation)), escorts);
        Groups.sync(owner, false);
    }

    private static void depart(Recruit recruit, GroupRecruit entity) {
        recruit.absent = entity.saveWithoutId(new CompoundTag());
        recruit.entity = null;
        entity.discard();
    }

    private static GroupRecruit ready(ServerLevel level, Group group, Recruit recruit) {
        if (recruit == null || recruit.absent != null || recruit.operation != null || recruit.expedition != null) return null;
        var mob = Groups.loaded(level, recruit);
        if (mob == null || !mob.isAlive() || mob.wounded() || mob.getTarget() != null
                || mob.blockPosition().distSqr(group.headquarters) > Groups.LOCAL_RADIUS * Groups.LOCAL_RADIUS) return null;
        return mob;
    }

    static void tick(ServerLevel level, Group group, long now) {
        if (group.report != null || !level.isLoaded(group.headquarters)
                || !Groups.headquartersExists(group, level.getServer())) return;
        Recruit leader = group.recruits.values().stream()
                .filter(unit -> unit.operation != null && unit.absent != null && unit.returns <= now)
                .findFirst().orElse(null);
        if (leader == null) return;
        if (!leader.missing && leader.returns > 0 && level.random.nextInt(100) < 27 - 10 * leader.escorts) {
            leader.missing = true;
            leader.returns = now + DELAY;
            GroupData.get(level.getServer()).setDirty();
            Groups.radio(level.getServer(), group, "missing", leader.operationPoint.toShortString());
            return;
        }
        for (Recruit escort : group.recruits.values()) {
            if (!leader.id.equals(escort.expedition)) continue;
            BlockPos feet = Groups.findSpawn(level, group);
            if (feet == null || !Groups.spawn(level, group, escort, feet)) return;
            escort.absent = null;
            escort.expedition = null;
            GroupData.get(level.getServer()).setDirty();
        }
        BlockPos feet = Groups.findSpawn(level, group);
        if (feet == null || !Groups.spawn(level, group, leader, feet)) return;
        leader.absent = null;
        leader.point = group.posts.getOrDefault(Post.RADIO, group.headquarters);
        leader.returns = 0;
        GroupData.get(level.getServer()).setDirty();
    }

    static void recover(ServerPlayer player, Group group, boolean rescue) {
        if (group == null || group.dimension == null || !player.serverLevel().dimension().location().equals(group.dimension)) return;
        Recruit leader = group.recruits.values().stream().filter(unit -> unit.operation != null && unit.missing && unit.absent != null)
                .findFirst().orElse(null);
        if (leader == null) { Groups.tell(player, "no_missing"); return; }
        if (rescue) {
            var last = leader.operationPoint.atY(player.blockPosition().getY());
            if (last.distSqr(player.blockPosition()) > 22 * 22
                    || dev.zombieworld.zones.ZoneManager.isSafe(player.serverLevel(), player.blockPosition())) {
                Groups.tell(player, "rescue_distance", last.toShortString());
                return;
            }
            leader.escorts++;
            Groups.radio(player.server, group, "rescued", player.getGameProfile().getName());
        } else {
            if (!Groups.owns(player, group) || !Groups.nearTerminal(player, group)) { Groups.tell(player, "need_terminal"); return; }
            leader.escorts = -2;
            Groups.radio(player.server, group, "recalled", Groups.callsign(group, leader));
        }
        leader.returns = 0;
        GroupData.get(player.server).setDirty();
        Groups.sync(player, false);
    }

    static void arrived(ServerLevel level, Group group, Recruit leader) {
        if (group.report != null || leader.operation == null || leader.absent != null) return;
        if (Boolean.getBoolean("zombieworld.groupShootTrace")) {
            var mob = Groups.loaded(level, leader);
            if (mob != null) com.mojang.logging.LogUtils.getLogger().info("ZW021_RADIO_ARRIVAL recruit={} position={} radio={}",
                    mob.getUUID(), mob.blockPosition(), leader.point);
        }
        group.report = leader.operation;
        group.reportPos = leader.operationPoint;
        group.reportEscorts = leader.escorts;
        group.reports++;
        leader.operation = null;
        leader.operationPoint = null;
        leader.point = null;
        leader.escorts = 0;
        leader.missing = false;
        GroupData.get(level.getServer()).setDirty();
        Groups.radio(level.getServer(), group, "returned_radio", Groups.callsign(group, leader),
                group.posts.getOrDefault(Post.RADIO, group.headquarters).toShortString(), group.reportPos.toShortString());
    }

    private GroupOperations() {}
}
