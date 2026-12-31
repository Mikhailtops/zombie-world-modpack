package dev.zombieworld.skills;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SkillActionPacket;
import dev.zombieworld.net.SyncSkillsPacket;
import dev.zombieworld.skills.SkillsData.Cooldown;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;

public final class Skills {
    private static final UUID KNOCKBACK = UUID.fromString("291c6a75-b9a0-41be-9a12-188f7112c3fd");
    private static final UUID SPEED = UUID.fromString("34be435b-dc81-48a9-b77d-924c6dc9da6f");
    private static final UUID HEALTH = UUID.fromString("37ba78a0-bb35-455e-8dea-6e6232b0e55d");

    private Skills() {}

    public static SkillsData.Profile profile(ServerPlayer player) {
        return SkillsData.get(player.server).profile(player);
    }

    public static int level(ServerPlayer player, SkillBranch branch) {
        var profile = profile(player);
        return profile.branch == branch ? profile.level : 0;
    }

    public static boolean playable(ServerPlayer player) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator();
    }

    public static void award(ServerPlayer player, SkillBranch branch, int amount) {
        if (playable(player) && level(player, branch) != 0) {
            addXp(player, amount);
        }
    }

    private static int addXp(ServerPlayer player, int amount) {
        var profile = profile(player);
        int previous = profile.level;
        int gained = SkillsData.get(player.server).award(player, amount);
        if (profile.level != previous) {
            applyAttributes(player);
            player.sendSystemMessage(Component.translatable("skill.zombieworld.level_up", profile.level));
        }
        return gained;
    }

    public static long now(ServerPlayer player) {
        return player.server.overworld().getGameTime();
    }

    public static boolean ready(ServerPlayer player, Cooldown slot) {
        return now(player) >= profile(player).cooldowns.getOrDefault(slot, 0L);
    }

    public static void cooldown(ServerPlayer player, Cooldown slot, int seconds) {
        profile(player).cooldowns.put(slot, now(player) + 20L * seconds);
        SkillsData.get(player.server).setDirty();
    }

    public static boolean extraContractAvailable(ServerPlayer player) {
        return level(player, SkillBranch.ENGINEER) >= 8 && profile(player).extraContractUsedDay != SkillsData.today();
    }

    public static boolean useExtraContract(ServerPlayer player) {
        if (!extraContractAvailable(player)) {
            return false;
        }
        profile(player).extraContractUsedDay = SkillsData.today();
        SkillsData.get(player.server).setDirty();
        return true;
    }

    public static int contractCash(ServerPlayer player, String type, int cash) {
        return "DELIVER".equals(type) ? cash : (int) Math.min(Integer.MAX_VALUE,
                Math.round(cash * (1 + level(player, SkillBranch.ENGINEER) * 0.01875)));
    }

    public static void openVault(ServerPlayer player) {
        int level = level(player, SkillBranch.ENGINEER);
        if (level == 0 || !playable(player)) {
            return;
        }
        award(player, SkillBranch.ENGINEER, 40);
        if (level >= 4 && player.getRandom().nextFloat() < 0.30f) {
            int cash = 30 + player.getRandom().nextInt(41);
            WalletItem.creditPlayer(player, cash);
            player.sendSystemMessage(Component.translatable("skill.zombieworld.vault_bonus", cash));
        }
    }

    public static int fuelTicks(ServerPlayer player, int ticks) {
        return level(player, SkillBranch.ENGINEER) >= 6 ? (int) Math.round(ticks * 1.15) : ticks;
    }

    public static boolean select(ServerPlayer player, SkillBranch branch) {
        if (branch == SkillBranch.NONE || profile(player).branch != SkillBranch.NONE) {
            return false;
        }
        change(player, branch, 1);
        return true;
    }

    public static boolean resetFree(ServerPlayer player) {
        var profile = profile(player);
        if (!profile.canFreeReset()) {
            return false;
        }
        profile.freeResetUsed = true;
        change(player, SkillBranch.NONE, 0);
        return true;
    }

    public static boolean resetWithToken(ServerPlayer player) {
        if (profile(player).branch == SkillBranch.NONE) {
            return false;
        }
        change(player, SkillBranch.NONE, 0);
        player.sendSystemMessage(Component.translatable("skill.zombieworld.reset_done"));
        return true;
    }

    private static void change(ServerPlayer player, SkillBranch branch, int level) {
        profile(player).setBranch(branch, level);
        SkillsData.get(player.server).setDirty();
        applyAttributes(player);
    }

    static void applyAttributes(ServerPlayer player) {
        modifier(player, Attributes.KNOCKBACK_RESISTANCE, KNOCKBACK,
                level(player, SkillBranch.ASSAULT) * 0.025, AttributeModifier.Operation.ADDITION);
        modifier(player, Attributes.MOVEMENT_SPEED, SPEED,
                level(player, SkillBranch.SCOUT) * 0.0125, AttributeModifier.Operation.MULTIPLY_BASE);
        modifier(player, Attributes.MAX_HEALTH, HEALTH,
                level(player, SkillBranch.MEDIC) * 0.5, AttributeModifier.Operation.ADDITION);
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void modifier(ServerPlayer player, Attribute attribute, UUID id, double amount, AttributeModifier.Operation operation) {
        var instance = player.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        instance.removeModifier(id);
        if (amount != 0) {
            instance.addTransientModifier(new AttributeModifier(id, "Zombie World specialization", amount, operation));
        }
    }

    public static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            applyAttributes(player);
        }
    }

    public static void respawned(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (!event.isEndConquered()) {
                deathPenalty(player);
            }
            applyAttributes(player);
        }
    }

    static void deathPenalty(ServerPlayer player) {
        var profile = profile(player);
        int loss = profile.xp * 15 / 100;
        if (loss > 0) {
            profile.xp -= loss;
            SkillsData.get(player.server).setDirty();
            player.sendSystemMessage(Component.translatable("skill.zombieworld.xp_lost", loss));
        }
    }

    public static SyncSkillsPacket snapshot(ServerPlayer player, boolean open) {
        var profile = profile(player);
        var cooldowns = new ArrayList<Integer>();
        for (Cooldown slot : Cooldown.values()) {
            cooldowns.add(profile.remainingSeconds(slot, now(player)));
        }
        int daily = profile.dailyXp();
        return new SyncSkillsPacket(open, profile.branch, profile.level, profile.xp, profile.nextLevelXp(),
                daily, SkillsData.rate(daily), profile.canFreeReset(), extraContractAvailable(player), cooldowns);
    }

    public static void handle(ServerPlayer player, SkillActionPacket packet) {
        if (!player.isAlive() || player.isSpectator()) {
            return;
        }
        switch (packet.action()) {
            case SELECT -> select(player, packet.branch());
            case RESET -> resetFree(player);
            case MARK_TARGET -> SkillCombat.markTarget(player);
            case REFRESH -> {}
        }
        ModNetwork.syncSkills(player, snapshot(player, packet.action() == SkillActionPacket.Action.REFRESH && packet.open()));
    }

    public static void register(RegisterCommandsEvent event) {
        var branches = Commands.argument("player", EntityArgument.player());
        for (SkillBranch branch : SkillBranch.values()) {
            branches.then(Commands.literal(branch.name().toLowerCase(Locale.ROOT))
                    .executes(ctx -> set(EntityArgument.getPlayer(ctx, "player"), branch, 1))
                    .then(Commands.argument("level", IntegerArgumentType.integer(1, 8))
                            .executes(ctx -> set(EntityArgument.getPlayer(ctx, "player"), branch,
                                    IntegerArgumentType.getInteger(ctx, "level")))));
        }
        event.getDispatcher().register(Commands.literal("zwskill")
                .then(Commands.literal("status").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    var state = snapshot(player, false);
                    player.sendSystemMessage(Component.translatable("skill.zombieworld.status",
                            Component.translatable(state.branch().translationKey()), state.level(), state.xp(),
                            state.nextXp(), state.dailyXp(), state.rate()));
                    return 1;
                }))
                .then(Commands.literal("set").requires(source -> source.hasPermission(2)).then(branches))
                .then(Commands.literal("reset").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> set(EntityArgument.getPlayer(ctx, "player"), SkillBranch.NONE, 0))))
                .then(Commands.literal("addxp").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 1_000_000)).executes(ctx -> {
                                    int gained = addXp(EntityArgument.getPlayer(ctx, "player"),
                                            IntegerArgumentType.getInteger(ctx, "amount"));
                                    ctx.getSource().sendSuccess(() -> Component.translatable("skill.zombieworld.xp_awarded", gained), false);
                                    return gained;
                                })))));
    }

    private static int set(ServerPlayer player, SkillBranch branch, int level) {
        change(player, branch, level);
        ModNetwork.syncSkills(player, snapshot(player, false));
        return 1;
    }
}
