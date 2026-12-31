package dev.zombieworld.events;

import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.patrols.EasyNpcSpawner;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

final class Skirmish {
    final Faction first;
    final Faction second;
    private final Map<UUID, Faction> members = new HashMap<>();
    private final Map<UUID, Faction> helpers = new HashMap<>();
    private final Set<UUID> betrayed = new HashSet<>();
    private boolean resolved;

    Skirmish(Faction first, List<Mob> firstGroup, Faction second, List<Mob> secondGroup) {
        this(first, second);
        firstGroup.forEach(mob -> members.put(mob.getUUID(), first));
        secondGroup.forEach(mob -> members.put(mob.getUUID(), second));
    }

    private Skirmish(Faction first, Faction second) {
        this.first = first;
        this.second = second;
    }

    boolean resolved() {
        return resolved;
    }

    void target(ServerLevel city) {
        if (resolved) {
            return;
        }
        List<Mob> left = living(city, first);
        List<Mob> right = living(city, second);
        assign(left, right);
        assign(right, left);
    }

    private List<Mob> living(ServerLevel city, Faction faction) {
        return members.entrySet().stream().filter(entry -> entry.getValue() == faction)
                .map(entry -> city.getEntity(entry.getKey()))
                .filter(Mob.class::isInstance).map(Mob.class::cast).filter(Mob::isAlive).toList();
    }

    private static void assign(List<Mob> group, List<Mob> opponents) {
        for (Mob mob : group) {
            if (mob.getTarget() != null && mob.getTarget().isAlive()
                    || opponents.isEmpty() || mob.getTags().contains(EasyNpcSpawner.ROAMING_BANDIT)) {
                continue;
            }
            Mob nearest = null;
            double min = 48 * 48;
            for (Mob opponent : opponents) {
                double distance = opponent.distanceToSqr(mob);
                if (distance < min) {
                    nearest = opponent;
                    min = distance;
                }
            }
            if (nearest != null) {
                mob.setTarget(nearest);
            }
        }
    }

    boolean died(ServerLevel city, EventData.ActiveEvent event, UUID casualty, ServerPlayer killer) {
        Faction defeated = members.remove(casualty);
        if (defeated == null || resolved) {
            return false;
        }
        Faction ally = defeated == first ? second : first;
        FactionData rep = FactionData.get(city.getServer());
        if (killer != null && !betrayed.contains(killer.getUUID())) {
            Faction chosen = helpers.get(killer.getUUID());
            if (chosen == defeated) {
                helpers.remove(killer.getUUID());
                betrayed.add(killer.getUUID());
            } else if (chosen == ally || rep.getPlayerScore(killer, ally) >= 0
                    && rep.getPlayerScore(killer, ally) >= rep.getPlayerScore(killer, defeated)) {
                helpers.put(killer.getUUID(), ally);
                rep.addScore(killer.getStringUUID(), ally, 5);
                killer.sendSystemMessage(Component.literal("[" + ally.displayName() + "] Помощь в стычке · +5 репутации."));
            }
        }
        if (!members.containsValue(defeated)) {
            resolved = true;
            if (!living(city, ally).isEmpty()) {
                for (var entry : helpers.entrySet()) {
                    if (entry.getValue() == ally) {
                        rep.addScore(entry.getKey().toString(), ally, 15);
                        ServerPlayer player = city.getServer().getPlayerList().getPlayer(entry.getKey());
                        if (player != null) {
                            player.sendSystemMessage(Component.literal("[" + ally.displayName()
                                    + "] Победа в стычке · +15 репутации."));
                            EventManager.scoutEvent(player, event.pos);
                        }
                    }
                }
                EventManager.radio(city.getServer(), event, " — победа фракции «" + ally.displayName() + "».");
            }
        }
        return true;
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString("first", first.id());
        tag.putString("second", second.id());
        tag.putBoolean("resolved", resolved);
        tag.put("members", saveFactions(members));
        tag.put("helpers", saveFactions(helpers));
        var rejected = new ListTag();
        for (UUID player : betrayed) {
            var entry = new CompoundTag();
            entry.putUUID("id", player);
            rejected.add(entry);
        }
        tag.put("betrayed", rejected);
        return tag;
    }

    static Skirmish load(CompoundTag tag) {
        Faction first = Faction.byId(tag.getString("first"));
        Faction second = Faction.byId(tag.getString("second"));
        if (first == null || second == null || first == second) {
            return null;
        }
        var skirmish = new Skirmish(first, second);
        skirmish.resolved = tag.getBoolean("resolved");
        loadFactions(tag.getList("members", Tag.TAG_COMPOUND), skirmish.members);
        loadFactions(tag.getList("helpers", Tag.TAG_COMPOUND), skirmish.helpers);
        for (Tag entry : tag.getList("betrayed", Tag.TAG_COMPOUND)) {
            if (entry instanceof CompoundTag compound && compound.hasUUID("id")) {
                skirmish.betrayed.add(compound.getUUID("id"));
            }
        }
        return skirmish;
    }

    private static ListTag saveFactions(Map<UUID, Faction> values) {
        var tags = new ListTag();
        values.forEach((id, faction) -> {
            var entry = new CompoundTag();
            entry.putUUID("id", id);
            entry.putString("faction", faction.id());
            tags.add(entry);
        });
        return tags;
    }

    private static void loadFactions(ListTag tags, Map<UUID, Faction> values) {
        for (Tag tag : tags) {
            if (tag instanceof CompoundTag entry && entry.hasUUID("id")) {
                Faction faction = Faction.byId(entry.getString("faction"));
                if (faction != null) {
                    values.put(entry.getUUID("id"), faction);
                }
            }
        }
    }
}
