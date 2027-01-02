package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.groups.GroupData.Recruit;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.net.GroupActionPacket;
import dev.zombieworld.zones.ZoneManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;

final class GroupHeadquarters {
    static final long MAX_TREASURY = 10_000_000L;
    static final int ALARM_RANGE = 45;

    static boolean pay(ServerPlayer player, Group group, int price) {
        if (group.treasury < price) return WalletItem.chargePlayer(player, price);
        group.treasury -= price;
        GroupData.get(player.server).setDirty();
        return true;
    }

    static void refund(ServerPlayer player, Group group, int price, boolean treasury) {
        if (treasury) {
            group.treasury += price;
            GroupData.get(player.server).setDirty();
        } else WalletItem.creditPlayer(player, price);
    }

    static int workshopPrice(Group group, int price) {
        return group.profile == Profile.WORKSHOP ? (price * 4 + 4) / 5 : price;
    }

    static void configure(ServerPlayer player, Group group, GroupActionPacket packet) {
        if (group == null) return;
        var data = GroupData.get(player.server);
        if (packet.action() == GroupActionPacket.Action.DEPOSIT) {
            int amount = packet.amount();
            if (amount < 1 || amount > 100_000 || group.treasury + amount > MAX_TREASURY) {
                Groups.tell(player, "invalid_deposit");
                return;
            }
            if (!WalletItem.chargePlayer(player, amount)) { Groups.tell(player, "funds", amount); return; }
            group.treasury += amount;
            Groups.tell(player, "deposited", amount);
        } else {
            if (!Groups.owns(player, group) || !Groups.nearTerminal(player, group)) {
                Groups.tell(player, "need_terminal");
                return;
            }
            switch (packet.action()) {
                case UNIFORM -> {
                    if (!RecruitGuns.available(packet.weapon())) { Groups.tell(player, "gun_unavailable"); return; }
                    group.defaultArmor = packet.armor();
                    group.defaultWeapon = packet.weapon();
                    Groups.tell(player, "uniform_saved");
                }
                case PROFILE -> {
                    if (GroupCatalog.rank(group.xp) < 2 || packet.profile() == Profile.NONE) {
                        Groups.tell(player, "rank_required", 2);
                        return;
                    }
                    group.profile = packet.profile();
                    Groups.tell(player, "profile_saved", Component.translatable(GroupCatalog.key(group.profile)));
                }
                case SET_POST -> {
                    BlockPos spot = Groups.aimPoint(player);
                    if (spot == null || !player.serverLevel().isLoaded(spot) || spot.distSqr(group.headquarters) > 36 * 36
                            || (!group.adminSite && (ZoneManager.isSafe(player.serverLevel(), spot)
                            || !Groups.allows(player.serverLevel(), spot, group.owner)))) {
                        Groups.tell(player, "bad_order");
                        return;
                    }
                    group.posts.put(packet.post(), spot.immutable());
                    Groups.tell(player, "post_saved", Component.translatable(GroupCatalog.key(packet.post())), spot.toShortString());
                }
                case REDEEM -> {
                    var inventory = player.getInventory();
                    var item = ModItems.GROUP_DOGTAG.get();
                    int redeemed = 0;
                    for (int slot = 0; slot < inventory.getContainerSize() && redeemed < 8; slot++) {
                        var stack = inventory.getItem(slot);
                        if (stack.is(item)) {
                            int count = Math.min(8 - redeemed, stack.getCount());
                            stack.shrink(count);
                            redeemed += count;
                        }
                    }
                    if (redeemed == 0) { Groups.tell(player, "no_dogtags"); return; }
                    group.xp += redeemed * 6;
                    WalletItem.creditPlayer(player, redeemed * 25L);
                    Groups.tell(player, "redeemed", redeemed, redeemed * 25, redeemed * 6);
                }
                case SUPPLY_DROP -> {
                    if (Groups.clock(player.server) < group.nextDispatch) {
                        Groups.tell(player, "dispatch_blocked");
                        return;
                    }
                    boolean treasury = group.treasury >= 300;
                    if (!pay(player, group, 300)) { Groups.tell(player, "funds", 300); return; }
                    var event = dev.zombieworld.events.EventManager.instance();
                    boolean dropped = event != null && event.spawnMarketDrop(player.serverLevel(), group.headquarters,
                            java.util.List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 16),
                                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW, 24)), group.name);
                    if (!dropped) {
                        refund(player, group, 300, treasury);
                        Groups.tell(player, "no_landing");
                        return;
                    }
                    group.nextDispatch = Groups.clock(player.server) + 1200;
                    Groups.radio(player.server, group, "supply_drop");
                }
                default -> { return; }
            }
        }
        data.setDirty();
        Groups.sync(player, false);
    }

    static BlockPos idle(Group group, Recruit unit, long now) {
        if (unit.operation != null && unit.absent == null && unit.point != null && unit.order == Order.HOME) return unit.point;
        if (group.alarmUntil > now && group.alarmPos != null) {
            return group.posts.getOrDefault(Post.GATE, group.headquarters);
        }
        if (unit.order == Order.POST) return unit.point == null ? group.posts.getOrDefault(Post.GATE, group.headquarters) : unit.point;
        Post[] cycle = {Post.GATE, Post.REST, Post.BENCH, Post.REST};
        int slot = Math.floorMod(now / 520 + unit.id.hashCode(), cycle.length);
        return group.posts.getOrDefault(cycle[slot], group.headquarters);
    }

    static void detect(ServerLevel level, Group group, long now) {
        if (group.headquarters == null || group.alarmUntil > now || !level.isLoaded(group.headquarters)) return;
        BlockPos hq = group.headquarters;
        var area = new net.minecraft.world.phys.AABB(hq).inflate(ALARM_RANGE);
        var data = GroupData.get(level.getServer());
        // Hostile factions (Iron Dogs / groups at WAR) trigger full-range alarm immediately.
        var raiders = level.getEntitiesOfClass(LivingEntity.class, area, actor -> actor.isAlive()
                && actor.blockPosition().distSqr(hq) < ALARM_RANGE * ALARM_RANGE
                && !ZoneManager.isSafe(level, actor.blockPosition())
                && (actor instanceof GroupRecruit
                        || actor instanceof Player victim && !victim.isCreative() && !victim.isSpectator())
                && GroupDiplomacy.relation(data, group.id, GroupDiplomacy.groupOf(data, actor), now) == Relation.WAR);
        if (!raiders.isEmpty()) {
            alarm(level, group, raiders.get(0).blockPosition(), now);
            return;
        }
        // Ordinary monsters only raise the alarm when a real pack (3+) reaches the surface perimeter (18m, ±6y).
        var nearArea = new net.minecraft.world.phys.AABB(hq).inflate(18, 6, 18);
        var monsters = level.getEntitiesOfClass(Monster.class, nearArea, actor -> actor.isAlive()
                && Math.abs(actor.getBlockY() - hq.getY()) <= 6
                && actor.blockPosition().distSqr(hq) <= 18 * 18
                && !ZoneManager.isSafe(level, actor.blockPosition()));
        if (monsters.size() >= 3) {
            alarm(level, group, monsters.get(0).blockPosition(), now);
        }
    }

    static void alarm(ServerLevel level, Group group, BlockPos pos, long now) {
        group.alarmPos = pos.immutable();
        group.alarmUntil = now + 1600;
        var data = GroupData.get(level.getServer());
        data.setDirty();
        Groups.radio(level.getServer(), group, "base_alarm", pos.toShortString());
        for (Group ally : data.groups.values()) {
            if (ally != group && GroupDiplomacy.relation(data, group.id, ally.id, now) == Relation.ALLY)
                Groups.radio(level.getServer(), ally, "ally_alarm", group.name, pos.toShortString());
        }
        for (Recruit recruit : group.recruits.values()) {
            if (recruit.order != Order.HOME && recruit.order != Order.POST || recruit.entity == null) continue;
            if (level.getEntity(recruit.entity) instanceof GroupRecruit mob) mob.getNavigation().stop();
        }
    }

    private GroupHeadquarters() {}
}
