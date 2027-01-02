package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.Relation;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.net.GroupActionPacket.Action;
import dev.zombieworld.net.SyncGroupPacket.Standing;
import dev.zombieworld.zones.ZoneManager;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;

final class GroupDiplomacy {
    static final UUID IRON_DOGS = UUID.fromString("da5d903c-ccad-45ac-9803-31465ef92611");
    static final long WARNING = 1200;
    static final long TRUCE = 12000;

    record Pair(UUID a, UUID b) {
        Pair {
            if (a.compareTo(b) > 0) { UUID swap = a; a = b; b = swap; }
        }
    }

    static final class Pact {
        Relation state = Relation.NEUTRAL;
        UUID requestedBy;
        Action request;
        long expires, warAt, truceUntil;

        CompoundTag save(Pair pair) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("A", pair.a);
            tag.putUUID("B", pair.b);
            tag.putString("State", state.name());
            if (requestedBy != null && request != null) {
                tag.putUUID("RequestedBy", requestedBy);
                tag.putString("Request", request.name());
                tag.putLong("Expires", expires);
            }
            tag.putLong("WarAt", warAt);
            tag.putLong("TruceUntil", truceUntil);
            return tag;
        }

        static Pact load(CompoundTag tag) {
            var pact = new Pact();
            pact.state = GroupData.read(Relation.class, tag.getString("State"), Relation.NEUTRAL);
            if (tag.hasUUID("RequestedBy")) {
                pact.requestedBy = tag.getUUID("RequestedBy");
                pact.request = GroupData.read(Action.class, tag.getString("Request"), null);
                pact.expires = tag.getLong("Expires");
            }
            pact.warAt = tag.getLong("WarAt");
            pact.truceUntil = tag.getLong("TruceUntil");
            return pact;
        }

        boolean pending(long now) { return request != null && requestedBy != null && expires > now; }
    }

    static UUID groupOf(GroupData data, Entity entity) {
        if (entity instanceof GroupRecruit recruit) return recruit.groupId();
        if (entity instanceof Player player) {
            Group group = data.forMember(player.getUUID());
            return group == null ? null : group.id;
        }
        return null;
    }

    static Relation relation(GroupData data, UUID a, UUID b, long now) {
        if (a == null || b == null) return Relation.NEUTRAL;
        if (a.equals(b)) return Relation.ALLY;
        if (a.equals(IRON_DOGS) || b.equals(IRON_DOGS)) return Relation.WAR;
        Pact pact = data.relations.get(new Pair(a,b));
        return pact == null || pact.state == Relation.WAR && now < pact.warAt ? Relation.NEUTRAL : pact.state;
    }

    static boolean hostile(ServerLevel level, GroupRecruit recruit, LivingEntity target) {
        if (target == null || target == recruit || !target.isAlive()
                || ZoneManager.isSafe(level, recruit.blockPosition()) || ZoneManager.isSafe(level, target.blockPosition())) return false;
        if (target instanceof Monster) return true;
        if (target instanceof Player player && (player.isCreative() || player.isSpectator())) return false;
        if (target instanceof GroupRecruit other && other.wounded()) return false;
        var data = GroupData.get(level.getServer());
        UUID opponent = groupOf(data, target);
        if (opponent == null) return false;
        long now = Groups.clock(level.getServer());
        Relation direct = relation(data, recruit.groupId(), opponent, now);
        if (direct != Relation.NEUTRAL) return direct == Relation.WAR;
        return data.relations.entrySet().stream().anyMatch(entry -> {
            Pair pair = entry.getKey();
            UUID ally = pair.a.equals(recruit.groupId()) ? pair.b : pair.b.equals(recruit.groupId()) ? pair.a : null;
            return ally != null && entry.getValue().state == Relation.ALLY
                    && relation(data, ally, opponent, now) == Relation.WAR;
        });
    }

    static boolean blocks(ServerLevel level, Entity source, LivingEntity victim) {
        if (source == null || source == victim) return false;
        if (!(source instanceof Player) && !(source instanceof GroupRecruit)) return false;
        if (!(source instanceof GroupRecruit) && !(victim instanceof Player) && !(victim instanceof GroupRecruit)) return false;
        var data = GroupData.get(level.getServer());
        UUID a = groupOf(data, source), b = groupOf(data, victim);
        long now = Groups.clock(level.getServer());
        if (a != null && b != null) {
            Relation relation = relation(data, a, b, now);
            if (relation == Relation.ALLY) return true;
            Pact pact = data.relations.get(new Pair(a,b));
            if (pact != null && pact.state == Relation.WAR && now < pact.warAt) return true;
            if (relation == Relation.WAR && (ZoneManager.isSafe(level, source.blockPosition())
                    || ZoneManager.isSafe(level, victim.blockPosition()))) return true;
        }
        return source instanceof GroupRecruit recruit && !hostile(level, recruit, victim);
    }

    static void change(ServerPlayer player, Group source, String other, Action action) {
        if (!Groups.owns(player, source)) return;
        var data = GroupData.get(player.server);
        Group target = data.groups.values().stream().filter(group -> group.name.equalsIgnoreCase(other.strip()))
                .findFirst().orElse(null);
        if (target == null || target == source) { Groups.tell(player, "no_group"); return; }
        long now = Groups.clock(player.server);
        var pact = data.relations.computeIfAbsent(new Pair(source.id, target.id), ignored -> new Pact());
        if (action == Action.DECLARE_WAR) {
            if (pact.state == Relation.WAR || now < pact.truceUntil) {
                Groups.tell(player, "war_unavailable", Groups.secondsUntil(pact.truceUntil, now));
                return;
            }
            pact.state = Relation.WAR;
            pact.warAt = now + WARNING;
            pact.request = null;
            announcement(player, source, target, "war_warning");
        } else {
            if (action == Action.PROPOSE_ALLY && pact.state != Relation.NEUTRAL
                    || action == Action.PROPOSE_PEACE && pact.state != Relation.WAR) {
                Groups.tell(player, "pact_unavailable");
                return;
            }
            if (pact.pending(now) && pact.request == action && target.id.equals(pact.requestedBy)) {
                pact.state = action == Action.PROPOSE_ALLY ? Relation.ALLY : Relation.NEUTRAL;
                if (action == Action.PROPOSE_PEACE) pact.truceUntil = now + TRUCE;
                pact.request = null;
                pact.warAt = 0;
                announcement(player, source, target, action == Action.PROPOSE_ALLY ? "alliance_signed" : "peace_signed");
            } else {
                pact.request = action;
                pact.requestedBy = source.id;
                pact.expires = now + 2400;
                Groups.radio(player.server, target, action == Action.PROPOSE_ALLY ? "ally_offer" : "peace_offer", source.name);
                Groups.tell(player, "pact_sent", target.name);
            }
        }
        data.setDirty();
        Groups.sync(player, false);
    }

    private static void announcement(ServerPlayer player, Group source, Group target, String key) {
        Groups.radio(player.server, source, key, target.name);
        Groups.radio(player.server, target, key, source.name);
    }

    static List<Standing> standings(GroupData data, Group source, long now) {
        List<Standing> rows = new java.util.ArrayList<>();
        rows.add(new Standing("!iron_dogs", Relation.WAR, 0, 0, null));
        data.groups.values().stream().filter(group -> group != source).limit(127).forEach(other -> {
            var pact = data.relations.get(new Pair(source.id, other.id));
            rows.add(new Standing(other.name, pact == null ? Relation.NEUTRAL : pact.state,
                    pact == null ? 0 : Groups.secondsUntil(pact.warAt, now),
                    pact == null ? 0 : Groups.secondsUntil(pact.truceUntil, now),
                    pact != null && pact.pending(now) && other.id.equals(pact.requestedBy) ? pact.request : null));
        });
        return rows;
    }

    private GroupDiplomacy() {}
}
