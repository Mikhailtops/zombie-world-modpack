package dev.zombieworld.groups;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.zombieworld.blocks.ModBlocks;
import dev.zombieworld.groups.GroupCatalog.*;
import static dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.groups.GroupData.Recruit;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.loot.ClaimProtection;
import dev.zombieworld.net.GroupActionPacket;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncGroupPacket;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

public final class Groups {
    private record Invitation(UUID group, long expires) {}

    static final int LOCAL_RADIUS = 18;
    private static final int AIM_RANGE = 26;
    private static final int ORDER_RANGE = 56;
    private static final int KILL_DAILY_LIMIT = 36;
    private static final int KILL_XP = 2;
    private static final Map<UUID, Invitation> INVITES = new HashMap<>();
    private static final Map<UUID, Long> ACTIONS = new HashMap<>();
    private static final Map<UUID, Long> GREETINGS = new HashMap<>();

    private static final class Claims {
        static final ClaimProtection API = new ClaimProtection();
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zwgroup")
                .executes(ctx -> { sync(ctx.getSource().getPlayerOrException(), true); return 1; })
                .then(Commands.literal("raid").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("group", StringArgumentType.string()).executes(ctx -> {
                            return startAdminRaid(ctx.getSource(), StringArgumentType.getString(ctx, "group"), 0);
                        }).then(Commands.argument("tier", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3))
                                .executes(ctx -> startAdminRaid(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "group"),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "tier"))))))
                .then(Commands.literal("wave").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("group", StringArgumentType.string()).executes(ctx -> {
                            return startAdminWave(ctx.getSource(), StringArgumentType.getString(ctx, "group"), 0);
                        }).then(Commands.argument("tier", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3))
                                .executes(ctx -> startAdminWave(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "group"),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "tier"))))))
                .then(Commands.literal("invite").then(Commands.argument("player", EntityArgument.player())
                        .executes(ctx -> { invite(ctx.getSource().getPlayerOrException(),
                                EntityArgument.getPlayer(ctx, "player")); return 1; })))
                .then(Commands.literal("accept").executes(ctx -> { accept(ctx.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("leave").executes(ctx -> { leave(ctx.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("dissolve").then(Commands.literal("confirm").executes(ctx -> {
                    dissolve(ctx.getSource().getPlayerOrException()); return 1;
                })))
                .then(Commands.literal("kick").then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer owner = ctx.getSource().getPlayerOrException();
                    kick(owner, StringArgumentType.getString(ctx, "name"));
                    return 1;
                }))));
    }

    private static int startAdminRaid(net.minecraft.commands.CommandSourceStack source, String name, int tier) {
        Group target = GroupData.get(source.getServer()).groups.values().stream()
                .filter(group -> group.name.equalsIgnoreCase(name)).findFirst().orElse(null);
        ServerLevel level = target == null ? null : headquartersLevel(source.getServer(), target);
        int chosen = tier > 0 ? tier : (target == null ? 1 : GroupCatalog.rank(target.xp) >= 4 ? 3 : GroupCatalog.rank(target.xp) >= 2 ? 2 : 1);
        boolean success = level != null && IronDogs.schedule(level, target, clock(source.getServer()), chosen);
        if (success) source.sendSuccess(() -> Component.translatable("group.zombieworld.raid_scheduled", name + " (C" + chosen + ")"), true);
        else source.sendFailure(Component.translatable("group.zombieworld.raid_unavailable", name));
        return success ? 1 : 0;
    }

    private static int startAdminWave(net.minecraft.commands.CommandSourceStack source, String name, int tier) {
        Group target = GroupData.get(source.getServer()).groups.values().stream()
                .filter(group -> group.name.equalsIgnoreCase(name)).findFirst().orElse(null);
        ServerLevel level = target == null ? null : headquartersLevel(source.getServer(), target);
        int chosen = tier > 0 ? tier : (target == null ? 1 : GroupCatalog.rank(target.xp) >= 4 ? 3 : GroupCatalog.rank(target.xp) >= 2 ? 2 : 1);
        boolean success = level != null && GroupZombieWave.schedule(level, target, clock(source.getServer()), chosen);
        if (success) source.sendSuccess(() -> Component.translatable("group.zombieworld.wave_scheduled", name + " (C" + chosen + ")"), true);
        else source.sendFailure(Component.translatable("group.zombieworld.wave_unavailable", name));
        return success ? 1 : 0;
    }

    public static void action(ServerPlayer player, GroupActionPacket packet) {
        if (player.isSpectator()) return;
        long tick = clock(player.server);
        if (tick < ACTIONS.getOrDefault(player.getUUID(), Long.MIN_VALUE)) return;
        ACTIONS.put(player.getUUID(), tick + 3);
        var data = GroupData.get(player.server);
        var group = data.forMember(player.getUUID());
        switch (packet.action()) {
            case OPEN, REFRESH -> sync(player, packet.action() == GroupActionPacket.Action.OPEN);
            case CREATE -> create(player, packet.text(), packet.palette(), packet.emblem());
            case ACCEPT -> accept(player);
            case INVITE -> invite(player, player.server.getPlayerList().getPlayerByName(packet.text()));
            case LEAVE -> leave(player);
            case HIRE -> hire(player, group, packet.role(), packet.skin(), packet.armor(), packet.weapon(), packet.order());
            case ORDER -> order(player, group, packet.recruit(), packet.order());
            case RESUPPLY -> resupply(player, group, packet.recruit());
            case REPAIR -> repair(player, group, packet.recruit());
            case REFIT -> refit(player, group, packet.recruit(), packet.armor(), packet.weapon());
            case DISMISS -> dismiss(player, group, packet.recruit());
            case DISPATCH -> GroupOperations.send(player, group, packet.recruit(), packet.operation(), packet.amount());
            case UNIFORM, PROFILE, SET_POST, DEPOSIT, REDEEM, SUPPLY_DROP -> GroupHeadquarters.configure(player, group, packet);
            case RECALL, RESCUE -> GroupOperations.recover(player, group, packet.action() == GroupActionPacket.Action.RESCUE);
            case PROPOSE_ALLY, DECLARE_WAR, PROPOSE_PEACE -> GroupDiplomacy.change(player, group, packet.text(), packet.action());
            case CLAIM -> claim(player, group);
            case LOCATE -> locate(player, group);
        }
    }

    public static boolean belongs(Player player, GroupRecruit recruit) {
        if (!(player instanceof ServerPlayer serverPlayer)) return false;
        Group group = GroupData.get(serverPlayer.server).groups.get(recruit.groupId());
        return group != null && group.members.contains(player.getUUID());
    }

    public static void terminal(ServerPlayer player, BlockPos pos) {
        GroupData data = GroupData.get(player.server);
        Group group = data.forMember(player.getUUID());
        if (group != null && group.owner.equals(player.getUUID()) && !atTerminal(group, player.serverLevel(), pos)) {
            ServerLevel level = player.serverLevel();
            boolean protectedSite = !Claims.API.allowsOwner(level, pos, player.getUUID()) || ZoneManager.isSafe(level, pos);
            boolean admin = isAdmin(player);
            if (protectedSite && !admin) {
                tell(player, "site_denied");
            } else if (data.groups.values().stream().anyMatch(other -> other != group && atTerminal(other, level, pos))) {
                tell(player, "site_taken");
            } else if (group.headquarters != null && headquartersExists(group, player.server)) {
                tell(player, "site_move");
            } else if (!group.recruits.isEmpty() && group.dimension != null
                    && !group.dimension.equals(level.dimension().location())) {
                tell(player, "site_dimension");
            } else {
                group.posts.clear();
                group.alarmPos = null;
                group.dogCamp = null;
                group.headquarters = pos.immutable();
                group.dimension = level.dimension().location();
                group.adminSite = protectedSite && admin;
                group.recruits.values().stream().filter(recruit -> recruit.order == Order.POST).forEach(recruit -> {
                    recruit.order = Order.HOME;
                    recruit.point = null;
                });
                data.setDirty();
                tell(player, "site_set", pos.toShortString());
            }
        }
        sync(player, true);
    }

    static boolean isAdmin(ServerPlayer player) {
        return player.isCreative() || player.hasPermissions(2);
    }

    private static boolean atTerminal(Group group, ServerLevel level, BlockPos pos) {
        return pos.equals(group.headquarters) && level.dimension().location().equals(group.dimension);
    }

    private static void create(ServerPlayer player, String requested, Palette palette, int emblem) {
        GroupData data = GroupData.get(player.server);
        String name = requested.strip().replaceAll(" +", " ");
        if (data.forMember(player.getUUID()) != null || name.length() < 3 || name.length() > 24
                || !name.matches("[\\p{L}\\p{N} _-]+") || emblem < 0 || emblem >= EMBLEM_COUNT) {
            tell(player, "bad_name");
        } else if (data.nameTaken(name)) {
            tell(player, "name_taken");
        } else if (!WalletItem.chargePlayer(player, CREATION_PRICE)) {
            tell(player, "funds", CREATION_PRICE);
        } else {
            UUID id = UUID.randomUUID();
            data.groups.put(id, new Group(id, player.getUUID(), name, palette, emblem));
            INVITES.remove(player.getUUID());
            data.setDirty();
            tell(player, "registered", name);
        }
        sync(player, false);
    }

    private static void invite(ServerPlayer owner, ServerPlayer target) {
        var data = GroupData.get(owner.server);
        Group group = data.forMember(owner.getUUID());
        if (!owns(owner, group) || group.members.size() >= GroupData.MAX_MEMBERS || target == null
                || data.forMember(target.getUUID()) != null) {
            tell(owner, "bad_invite");
            return;
        }
        INVITES.put(target.getUUID(), new Invitation(group.id, clock(owner.server) + 2400));
        tell(owner, "sent_invite", target.getGameProfile().getName());
        tell(target, "received_invite", group.name);
        sync(target, false);
    }

    private static void accept(ServerPlayer player) {
        var data = GroupData.get(player.server);
        Invitation invite = INVITES.remove(player.getUUID());
        Group group = invite == null || invite.expires < clock(player.server) ? null : data.groups.get(invite.group);
        if (group == null || group.members.size() >= GroupData.MAX_MEMBERS || data.forMember(player.getUUID()) != null) {
            tell(player, "bad_invite");
        } else {
            group.members.add(player.getUUID());
            data.setDirty();
            tell(player, "joined", group.name);
        }
        sync(player, false);
    }

    private static void leave(ServerPlayer player) {
        var data = GroupData.get(player.server);
        Group group = data.forMember(player.getUUID());
        if (group == null) return;
        if (owns(player, group)) {
            tell(player, "owner_leave");
        } else {
            group.members.remove(player.getUUID());
            data.setDirty();
            tell(player, "left");
        }
        sync(player, false);
    }

    private static void kick(ServerPlayer player, String name) {
        var data = GroupData.get(player.server);
        Group group = data.forMember(player.getUUID());
        var profile = player.server.getProfileCache().get(name).orElse(null);
        if (owns(player, group) && profile != null && !profile.getId().equals(group.owner)
                && group.members.remove(profile.getId())) {
            data.setDirty();
            tell(player, "kicked", name);
            ServerPlayer removed = player.server.getPlayerList().getPlayer(profile.getId());
            if (removed != null) {
                tell(removed, "left");
                sync(removed, false);
            }
        }
    }

    private static void dissolve(ServerPlayer player) {
        GroupData data = GroupData.get(player.server);
        Group group = data.forMember(player.getUUID());
        if (!owns(player, group)) return;
        data.groups.remove(group.id);
        data.relations.keySet().removeIf(pair -> group.id.equals(pair.a()) || group.id.equals(pair.b()));
        data.setDirty();
        for (UUID member : group.members) {
            ServerPlayer online = player.server.getPlayerList().getPlayer(member);
            if (online != null) {
                tell(online, "dissolved", group.name);
                sync(online, false);
            }
        }
    }

    static boolean owns(ServerPlayer player, Group group) {
        return group != null && group.owner.equals(player.getUUID());
    }

    private static void hire(ServerPlayer player, Group group, Role role, int skin, Armor armor, Weapon weapon, Order assignment) {
        if (!owns(player, group) || !nearTerminal(player, group)) {
            tell(player, "need_terminal");
            return;
        }
        long members = group.recruits.values().stream().filter(recruit -> recruit.role == Role.MEMBER).count();
        if (skin < 0 || skin >= SKIN_COUNT || role.rank > rank(group.xp)
                || (role == Role.MEMBER ? members >= capacity(group.xp)
                        : group.recruits.values().stream().anyMatch(recruit -> recruit.role == role))) {
            tell(player, "roster_limit");
            return;
        }
        if (!candidates(GroupData.get(player.server), group).contains(skin)) {
            tell(player, "candidate_taken");
            return;
        }
        BlockPos site = findSpawn(player.serverLevel(), group);
        if (site == null) {
            tell(player, "site_clear");
            return;
        }
        if (!RecruitGuns.available(weapon)) { tell(player, "gun_unavailable"); return; }
        int price = price(role, armor, weapon);
        boolean usesTreasury = group.treasury >= price;
        if (!GroupHeadquarters.pay(player, group, price)) {
            tell(player, "funds", price);
            return;
        }
        var recruit = new Recruit(UUID.randomUUID(), role, skin, armor, weapon);
        if (role != Role.MEMBER) recruit.callsign = allocateCallsign(GroupData.get(player.server), group, recruit);
        group.recruits.put(recruit.id, recruit);
        if (spawn(player.serverLevel(), group, recruit, site)) {
            if (assignment == Order.POST) recruit.order = Order.POST;
            GroupData.get(player.server).setDirty();
            tell(player, "hired", Component.translatable(key(role)), price);
        } else {
            group.recruits.remove(recruit.id);
            GroupHeadquarters.refund(player, group, price, usesTreasury);
            tell(player, "site_clear");
        }
        sync(player, false);
    }

    private static String allocateCallsign(GroupData data, Group group, Recruit recruit) {
        String base = group.callsign(recruit.role, recruit.skin);
        var used = data.groups.values().stream().flatMap(other -> other.recruits.values().stream()
                .filter(unit -> unit.role != Role.MEMBER).map(unit -> callsign(other, unit)))
                .collect(java.util.stream.Collectors.toSet());
        String result = base;
        int suffix = 2;
        while (used.contains(result)) result = base + "-" + suffix++;
        return result;
    }

    static String callsign(Group group, Recruit unit) {
        return unit.callsign.isEmpty() ? group.callsign(unit.role, unit.skin) : unit.callsign;
    }

    static boolean allows(ServerLevel level, BlockPos pos, UUID owner) {
        return Claims.API.allowsOwner(level, pos, owner);
    }

    static boolean unclaimed(ServerLevel level, BlockPos pos) {
        return Claims.API.at(level, pos) == ClaimProtection.State.UNCLAIMED;
    }

    private static List<Integer> candidates(GroupData data, Group group) {
        List<Integer> reserved = data.groups.values().stream().flatMap(other -> other.recruits.values().stream())
                .map(recruit -> recruit.skin).toList();
        List<Integer> available = java.util.stream.IntStream.range(0, SKIN_COUNT)
                .map(group::skin).filter(skin -> !reserved.contains(skin)).boxed().toList();
        if (!available.isEmpty()) return available;
        return java.util.stream.IntStream.range(0, SKIN_COUNT).map(group::skin)
                .filter(skin -> group.recruits.values().stream().noneMatch(recruit -> recruit.skin == skin)).boxed().toList();
    }

    private static void order(ServerPlayer player, Group group, UUID chosen, Order order) {
        if (group == null || group.headquarters == null || !player.serverLevel().dimension().location().equals(group.dimension)) {
            tell(player, "need_terminal");
            return;
        }
        BlockPos point = switch (order) {
            case POST, CLEAR -> aimPoint(player);
            case FOLLOW -> player.blockPosition();
            case HOME -> group.headquarters;
        };
        boolean adminNearHq = group.adminSite && point != null && point.distSqr(group.headquarters) <= 56 * 56;
        if (point == null || !player.serverLevel().isLoaded(point)
                || (!adminNearHq && ZoneManager.isSafe(player.serverLevel(), point))
                || (!adminNearHq && (order == Order.POST || order == Order.CLEAR)
                    && !Claims.API.allowsOwner(player.serverLevel(), point, group.owner))
                || (order == Order.POST && point.distSqr(group.headquarters) > 56 * 56)) {
            tell(player, "bad_order");
            return;
        }
        int count = 0;
        for (Recruit recruit : group.recruits.values()) {
            if (chosen != null && !chosen.equals(recruit.id)) continue;
            GroupRecruit mob = loaded(player.serverLevel(), recruit);
            if (mob == null || !mob.isAlive() || mob.wounded() || mob.distanceToSqr(player) > ORDER_RANGE * ORDER_RANGE) continue;
            recruit.order = order;
            recruit.point = point;
            recruit.following = order == Order.FOLLOW ? player.getUUID() : null;
            mob.setTarget(null);
            mob.getNavigation().stop();
            count++;
        }
        if (count > 0) GroupData.get(player.server).setDirty();
        tell(player, count == 0 ? "no_nearby" : "ordered", count, Component.translatable(key(order)));
        sync(player, false);
    }

    static BlockPos aimPoint(ServerPlayer player) {
        var eyes = player.getEyePosition();
        var vector = player.getLookAngle().scale(AIM_RANGE);
        var end = eyes.add(vector);
        BlockHitResult block = player.serverLevel().clip(new ClipContext(eyes, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
        var mob = ProjectileUtil.getEntityHitResult(player, eyes, block.getLocation(),
                player.getBoundingBox().expandTowards(vector).inflate(1.0), target -> target instanceof Monster,
                eyes.distanceToSqr(block.getLocation()));
        if (mob != null) return mob.getEntity().blockPosition();
        return block.getType() == HitResult.Type.BLOCK ? block.getBlockPos().relative(block.getDirection()) : null;
    }

    private static void resupply(ServerPlayer player, Group group, UUID chosen) {
        if (!owns(player, group) || !nearTerminal(player, group)) {
            tell(player, "need_terminal");
            return;
        }
        Recruit recruit = group.recruits.get(chosen);
        GroupRecruit mob = recruit == null ? null : loaded(player.serverLevel(), recruit);
        if (mob == null || !mob.isAlive() || mob.supply() >= recruit.weapon.supply
                || mob.blockPosition().distSqr(group.headquarters) > LOCAL_RADIUS * LOCAL_RADIUS) {
            tell(player, "supply_unavailable");
        } else if (!GroupHeadquarters.pay(player, group, RESUPPLY_PRICE)) {
            tell(player, "funds", RESUPPLY_PRICE);
        } else {
            mob.resupply(recruit.weapon);
            tell(player, "supplied");
        }
        sync(player, false);
    }

    private static void refit(ServerPlayer player, Group group, UUID chosen, Armor armor, Weapon weapon) {
        if (!owns(player, group) || !nearTerminal(player, group)) {
            tell(player, "need_terminal");
            return;
        }
        Recruit recruit = group.recruits.get(chosen);
        GroupRecruit mob = recruit == null ? null : loaded(player.serverLevel(), recruit);
        if (mob == null || !mob.isAlive() || mob.getTarget() != null
                || mob.blockPosition().distSqr(group.headquarters) > LOCAL_RADIUS * LOCAL_RADIUS
                || (armor == recruit.armor && weapon == recruit.weapon)) {
            tell(player, "refit_unavailable");
            return;
        }
        if (!RecruitGuns.available(weapon)) { tell(player, "gun_unavailable"); return; }
        int price = GroupHeadquarters.workshopPrice(group, refitPrice(recruit.armor, recruit.weapon, armor, weapon));
        if (!GroupHeadquarters.pay(player, group, price)) {
            tell(player, "funds", price);
            return;
        }
        if (armor != recruit.armor) armor.equip(mob);
        if (weapon != recruit.weapon) {
            mob.resupply(weapon);
        }
        recruit.armor = armor;
        recruit.weapon = weapon;
        GroupData.get(player.server).setDirty();
        tell(player, "refitted", price);
        sync(player, false);
    }

    private static void repair(ServerPlayer player, Group group, UUID id) {
        if (!owns(player, group) || !nearTerminal(player, group)) { tell(player, "need_terminal"); return; }
        Recruit unit = group.recruits.get(id);
        var mob = unit == null ? null : loaded(player.serverLevel(), unit);
        if (mob == null || !mob.isAlive() || mob.wounded() || mob.getTarget() != null
                || mob.blockPosition().distSqr(group.headquarters) > LOCAL_RADIUS * LOCAL_RADIUS) {
            tell(player, "refit_unavailable");
            return;
        }
        var equipment = new ArrayList<ItemStack>();
        mob.getArmorSlots().forEach(equipment::add);
        equipment.add(mob.getMainHandItem());
        if (equipment.stream().noneMatch(ItemStack::isDamaged)) { tell(player, "no_repairs"); return; }
        int cost = GroupHeadquarters.workshopPrice(group, 100);
        if (!GroupHeadquarters.pay(player, group, cost)) { tell(player, "funds", cost); return; }
        equipment.forEach(stack -> { if (stack.isDamaged()) stack.setDamageValue(0); });
        tell(player, "repaired", cost);
        sync(player, false);
    }

    public static void interceptSos(MinecraftServer server, BlockPos pos, int warning) {
        for (Group group : GroupData.get(server).groups.values()) {
            if (group.profile == Profile.RADIO_NODE && group.headquarters != null && headquartersExists(group, server))
                radio(server, group, "early_sos", pos.toShortString(), warning);
        }
    }

    static void greet(ServerPlayer player, GroupRecruit mob) {
        var data = GroupData.get(player.server);
        Group group = data.groups.get(mob.groupId());
        Recruit recruit = group == null ? null : group.recruits.get(mob.recruitId());
        if (recruit == null || !group.members.contains(player.getUUID()) || !nearTerminal(player, group)) return;
        long now = clock(player.server);
        if (GREETINGS.getOrDefault(player.getUUID(), Long.MIN_VALUE) > now) return;
        GREETINGS.put(player.getUUID(), now + 1800);
        String line = recruit.weapon.supply > 0 && mob.supply() == 0 ? "greet_ammo"
                : "greet_" + recruit.role.name().toLowerCase(java.util.Locale.ROOT);
        tell(player, line, mob.getDisplayName());
    }

    private static void dismiss(ServerPlayer player, Group group, UUID chosen) {
        if (!owns(player, group) || !nearTerminal(player, group)) {
            tell(player, "need_terminal");
            return;
        }
        Recruit recruit = group.recruits.get(chosen);
        GroupRecruit mob = recruit == null ? null : loaded(player.serverLevel(), recruit);
        if (mob == null || !mob.isAlive() || mob.getTarget() != null
                || mob.blockPosition().distSqr(group.headquarters) > LOCAL_RADIUS * LOCAL_RADIUS) {
            tell(player, "dismiss_unavailable");
            return;
        }
        group.recruits.remove(chosen);
        mob.discard();
        GroupData.get(player.server).setDirty();
        tell(player, "dismissed");
        sync(player, false);
    }

    private static void claim(ServerPlayer player, Group group) {
        if (!owns(player, group) || !nearTerminal(player, group) || group.report == null) {
            tell(player, "need_report");
            return;
        }
        Operation operation = group.report;
        group.report = null;
        group.reportPos = null;
        int escorts = group.reportEscorts;
        group.reportEscorts = 0;
        int reward = Math.max(20, operation.reward + 25 * escorts);
        int xp = Math.max(10, operation.xp + 8 * escorts);
        group.xp += xp;
        GroupData.get(player.server).setDirty();
        WalletItem.creditPlayer(player, reward);
        var bonus = switch (operation) {
            case CACHE, PARTS -> new ItemStack(Items.IRON_INGOT, 4);
            case EVACUATION, SOS -> new ItemStack(Items.GOLDEN_CARROT, 4);
            case ROADBLOCK, DEFENSE -> new ItemStack(Items.ARROW, 16);
        };
        player.getInventory().placeItemBackInInventory(bonus);
        tell(player, "report_claimed", reward, xp);
        sync(player, false);
    }

    private static void locate(ServerPlayer player, Group group) {
        if (group != null && group.headquarters != null) {
            tell(player, "coordinates", group.headquarters.toShortString(), group.dimension.toString());
        }
    }

    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var server = event.getServer();
        GroupMortar.tickShells(server);
        if (server.getTickCount() % 20 != 0) return;
        long now = clock(server);
        INVITES.values().removeIf(invite -> invite.expires <= now);
        var data = GroupData.get(server);
        for (Group group : new ArrayList<>(data.groups.values())) {
            if (group.headquarters == null) continue;
            ServerLevel level = headquartersLevel(server, group);
            if (level == null) continue;
            GroupHeadquarters.detect(level, group, now);
            GroupOperations.tick(level, group, now);
            IronDogs.tick(level, group, now);
            if (!data.groups.containsKey(group.id)) continue;
            GroupMortar.tickGroup(level, group, now);
            GroupZombieWave.tick(level, group, now);
        }
    }

    public static void attack(LivingAttackEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level
                && GroupDiplomacy.blocks(level, event.getSource().getEntity(), event.getEntity())) event.setCanceled(true);
    }

    public static void drops(net.minecraftforge.event.entity.living.LivingDropsEvent event) {
        IronDogs.drops(event);
    }

    static boolean revive(ServerPlayer player, GroupRecruit mob) {
        if (!belongs(player, mob) || !mob.wounded() || player.distanceToSqr(mob) > 25) return false;
        var stack = player.getMainHandItem();
        if (!stack.is(net.minecraft.tags.TagKey.create(Registries.ITEM,
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("zombieworld", "group_first_aid")))) {
            tell(player, "need_bandage");
            return false;
        }
        if (!player.isCreative()) stack.shrink(1);
        mob.stabilize();
        tell(player, "revived", mob.getDisplayName());
        return true;
    }

    private static boolean medicNearby(ServerLevel level, Group group, GroupRecruit patient) {
        return group.recruits.values().stream().filter(unit -> unit.role == Role.MEDIC).anyMatch(unit -> {
            GroupRecruit medic = loaded(level, unit);
            return medic != null && medic.isAlive() && !medic.wounded() && medic.distanceToSqr(patient) <= 16 * 16;
        });
    }

    public static void death(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level)) return;
        var data = GroupData.get(level.getServer());
        if (victim instanceof GroupRecruit mob) {
            if (mob.raider()) { IronDogs.death(level, mob, event.getSource().getEntity()); return; }
            Group group = data.groups.get(mob.groupId());
            Recruit recruit = group == null ? null : group.recruits.get(mob.recruitId());
            if (recruit != null && mob.getUUID().equals(recruit.entity)) {
                if (recruit.role == Role.MEMBER && medicNearby(level, group, mob) && mob.down(clock(level.getServer()))) {
                    event.setCanceled(true);
                    radio(level.getServer(), group, "wounded", mob.getDisplayName());
                    return;
                }
                group.recruits.remove(recruit.id);
                data.setDirty();
                radio(level.getServer(), group, "lost_recruit", mob.getDisplayName());
            }
            return;
        }
        if (!(victim instanceof Monster)) return;
        GroupZombieWave.death(level, victim, event.getSource().getEntity());
        Group group = null;
        if (event.getSource().getEntity() instanceof ServerPlayer player) group = data.forMember(player.getUUID());
        if (event.getSource().getEntity() instanceof GroupRecruit mob) group = data.groups.get(mob.groupId());
        if (group == null || group.headquarters == null) return;
        long day = clock(level.getServer()) / 24000L;
        if (group.killDay != day) {
            group.killDay = day;
            group.killXp = 0;
        }
        if (group.killXp < KILL_DAILY_LIMIT) {
            group.killXp += KILL_XP;
            group.xp += KILL_XP;
            data.setDirty();
        }
    }

    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        ACTIONS.remove(event.getEntity().getUUID());
        GREETINGS.remove(event.getEntity().getUUID());
    }

    public static void stopping(ServerStoppingEvent event) {
        INVITES.clear();
        ACTIONS.clear();
        GREETINGS.clear();
        GroupMortar.clear();
    }

    public static void sync(ServerPlayer player, boolean open) {
        var data = GroupData.get(player.server);
        var group = data.forMember(player.getUUID());
        var invitation = INVITES.get(player.getUUID());
        Group inviting = invitation == null || invitation.expires < clock(player.server) ? null : data.groups.get(invitation.group);
        long balance = WalletItem.totalPlayerBalance(player);
        if (group == null) {
            ModNetwork.sendGroup(player, SyncGroupPacket.empty(open, balance, inviting == null ? "" : inviting.name));
            return;
        }

        List<SyncGroupPacket.Unit> units = new ArrayList<>();
        long now = clock(player.server);
        for (Recruit recruit : group.recruits.values()) {
            GroupRecruit mob = loaded(player.serverLevel(), recruit);
            units.add(new SyncGroupPacket.Unit(recruit.id, recruit.role, recruit.skin, recruit.armor, recruit.weapon,
                    recruit.order, recruit.role == Role.MEMBER ? "" : callsign(group, recruit),
                    mob == null ? -1 : Math.round(mob.getHealth()), mob == null ? -1 : mob.supply(),
                    recruit.operation, secondsUntil(recruit.returns, now), recruit.missing,
                    recruit.expedition != null, mob != null && mob.wounded(),
                    recruit.missing && recruit.operationPoint != null ? recruit.operationPoint.toShortString() : ""));
        }
        List<String> members = group.members.stream().map(member -> player.server.getProfileCache().get(member)
                .map(com.mojang.authlib.GameProfile::getName).orElse(member.toString().substring(0, 8))).toList();
        ModNetwork.sendGroup(player, new SyncGroupPacket(open, balance, "", group.name, group.palette, group.emblem,
                owns(player, group), group.xp, group.headquarters != null, nearTerminal(player, group),
                group.headquarters == null ? "" : group.headquarters.toShortString(),
                members, candidates(data, group), units, secondsUntil(group.nextDispatch, now), group.report,
                group.reportPos == null ? "" : group.reportPos.toShortString(),
                new SyncGroupPacket.Headquarters(group.treasury, group.defaultArmor, group.defaultWeapon, group.profile,
                        group.posts.keySet().stream().mapToInt(value -> 1 << value.ordinal()).reduce(0, (a,b) -> a | b),
                        group.lastDogs == null ? "" : group.lastDogs.toShortString(), secondsUntil(group.alarmUntil, now),
                        secondsUntil(group.raidStarts, now)),
                GroupDiplomacy.standings(data, group, now)));
    }

    static int secondsUntil(long target, long now) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, (target - now + 19) / 20));
    }

    static boolean nearTerminal(ServerPlayer player, Group group) {
        if (group.headquarters == null || !player.serverLevel().dimension().location().equals(group.dimension)
                || player.blockPosition().distSqr(group.headquarters) > LOCAL_RADIUS * LOCAL_RADIUS
                || !player.serverLevel().isLoaded(group.headquarters)) return false;
        return player.serverLevel().getBlockState(group.headquarters).is(ModBlocks.GROUP_TERMINAL.get())
                && (group.adminSite || Claims.API.allowsOwner(player.serverLevel(), group.headquarters, group.owner));
    }

    static ServerLevel headquartersLevel(MinecraftServer server, Group group) {
        return group.dimension == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, group.dimension));
    }

    static boolean headquartersExists(Group group, MinecraftServer server) {
        ServerLevel level = headquartersLevel(server, group);
        return level != null && (!level.isLoaded(group.headquarters)
                || level.getBlockState(group.headquarters).is(ModBlocks.GROUP_TERMINAL.get()));
    }

    static GroupRecruit loaded(ServerLevel level, Recruit recruit) {
        return recruit.entity != null && level.getEntity(recruit.entity) instanceof GroupRecruit mob ? mob : null;
    }

    static BlockPos findSpawn(ServerLevel level, Group group) {
        for (BlockPos site : BlockPos.withinManhattan(group.headquarters, 4, 2, 4)) {
            if (site.distSqr(group.headquarters) < 2 || !level.isLoaded(site)
                    || !level.getBlockState(site).isAir() || !level.getBlockState(site.above()).isAir()
                    || !level.getBlockState(site.below()).isFaceSturdy(level, site.below(), net.minecraft.core.Direction.UP)
                    || (!group.adminSite && (ZoneManager.isSafe(level, site) || !Claims.API.allowsOwner(level, site, group.owner)))) continue;
            var box = GroupEntities.RECRUIT.get().getDimensions().makeBoundingBox(
                    site.getX() + 0.5, site.getY(), site.getZ() + 0.5);
            if (level.getEntities(null, box).isEmpty()) return site.immutable();
        }
        return null;
    }

    static boolean spawn(ServerLevel level, Group group, Recruit recruit, BlockPos site) {
        GroupRecruit mob = GroupEntities.RECRUIT.get().create(level);
        if (mob == null) return false;
        mob.enlist(group, recruit);
        if (recruit.absent != null) {
            UUID fresh = mob.getUUID();
            mob.load(recruit.absent.copy());
            mob.setUUID(fresh);
        }
        mob.moveTo(site.getX() + 0.5, site.getY(), site.getZ() + 0.5, level.random.nextFloat() * 360, 0);
        mob.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        recruit.entity = mob.getUUID();
        if (!level.addFreshEntity(mob)) {
            recruit.entity = null;
            return false;
        }
        recruit.order = Order.HOME;
        recruit.point = null;
        recruit.following = null;
        return true;
    }

    static long clock(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    static void radio(MinecraftServer server, Group group, String key, Object... arguments) {
        for (UUID member : group.members) {
            var player = server.getPlayerList().getPlayer(member);
            if (player == null) continue;
            player.sendSystemMessage(Component.literal("[" + group.name + " · 104.2 FM] ")
                    .withStyle(style -> style.withColor(group.palette.color))
                    .append(Component.translatable("group.zombieworld." + key, arguments)));
            player.playNotifySound(SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.MASTER, 0.65F, 1.1F);
        }
    }

    static void tell(ServerPlayer player, String key, Object... arguments) {
        Component msg = Component.translatable("group.zombieworld." + key, arguments);
        player.sendSystemMessage(msg);
        ModNetwork.noticeGroup(player, msg);
    }

    public static List<String> groupNames(MinecraftServer server) {
        return GroupData.get(server).groups.values().stream().map(g -> g.name).toList();
    }

    public static String groupNameOf(MinecraftServer server, UUID playerId) {
        Group g = GroupData.get(server).forMember(playerId);
        return g == null ? "" : g.name;
    }

    public static boolean adminStartRaid(MinecraftServer server, String name, int tier) {
        Group target = GroupData.get(server).groups.values().stream()
                .filter(g -> g.name.equalsIgnoreCase(name)).findFirst().orElse(null);
        ServerLevel level = target == null ? null : headquartersLevel(server, target);
        return level != null && IronDogs.schedule(level, target, clock(server), tier);
    }

    public static boolean adminStartWave(MinecraftServer server, String name, int tier) {
        Group target = GroupData.get(server).groups.values().stream()
                .filter(g -> g.name.equalsIgnoreCase(name)).findFirst().orElse(null);
        ServerLevel level = target == null ? null : headquartersLevel(server, target);
        int chosen = tier > 0 ? tier : (target == null ? 1 : GroupCatalog.rank(target.xp) >= 4 ? 3 : GroupCatalog.rank(target.xp) >= 2 ? 2 : 1);
        return level != null && GroupZombieWave.schedule(level, target, clock(server), chosen);
    }

    private Groups() {}
}
