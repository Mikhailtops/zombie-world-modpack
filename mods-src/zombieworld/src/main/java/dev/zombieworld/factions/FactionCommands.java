package dev.zombieworld.factions;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;

public final class FactionCommands {
    private static final SuggestionProvider<CommandSourceStack> FACTIONS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(new String[]{"oplot", "kordon", "stervyatniki", "black_dawn"}, builder);

    private FactionCommands() {}

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zwrep")
                .executes(ctx -> list(ctx.getSource()))
                .then(Commands.literal("list").executes(ctx -> list(ctx.getSource())))
                .then(Commands.literal("get")
                        .then(Commands.argument("faction", StringArgumentType.word())
                                .suggests(FACTIONS)
                                .executes(ctx -> get(ctx.getSource(), StringArgumentType.getString(ctx, "faction")))))
                .then(Commands.literal("set")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.argument("faction", StringArgumentType.word())
                                .suggests(FACTIONS)
                                .then(Commands.argument("value", IntegerArgumentType.integer(FactionData.MIN_SCORE, FactionData.MAX_SCORE))
                                        .executes(ctx -> set(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "faction"),
                                                IntegerArgumentType.getInteger(ctx, "value"), ctx.getSource().getPlayer()))
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(ctx -> set(ctx.getSource(), StringArgumentType.getString(ctx, "faction"),
                                                        IntegerArgumentType.getInteger(ctx, "value"),
                                                        EntityArgument.getPlayer(ctx, "player")))))))
                .then(Commands.literal("add")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.argument("faction", StringArgumentType.word())
                                .suggests(FACTIONS)
                                .then(Commands.argument("delta", IntegerArgumentType.integer(-200, 200))
                                        .executes(ctx -> add(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "faction"),
                                                IntegerArgumentType.getInteger(ctx, "delta"), ctx.getSource().getPlayer()))
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(ctx -> add(ctx.getSource(), StringArgumentType.getString(ctx, "faction"),
                                                        IntegerArgumentType.getInteger(ctx, "delta"),
                                                        EntityArgument.getPlayer(ctx, "player"))))))));
    }

    private static int list(CommandSourceStack source) {
        FactionData data = FactionData.get(source.getServer());
        StringBuilder sb = new StringBuilder("Репутация фракций:");
        for (Faction faction : Faction.values()) {
            int score = data.getScore(scope(source.getPlayer()), faction);
            TrustTier tier = TrustTier.fromScore(score);
            sb.append("\n- ").append(faction.displayName())
                    .append(" (").append(faction.id()).append("): ")
                    .append(score).append(" [").append(tier.displayName()).append(']');
        }
        source.sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int get(CommandSourceStack source, String rawFaction) {
        Faction faction = Faction.byId(rawFaction);
        if (faction == null) {
            return unknownFaction(source, rawFaction);
        }
        int score = FactionData.get(source.getServer()).getScore(scope(source.getPlayer()), faction);
        TrustTier tier = TrustTier.fromScore(score);
        source.sendSuccess(() -> Component.literal(
                faction.displayName() + " (" + faction.id() + "): " + score + " [" + tier.displayName() + "]"), false);
        return 1;
    }

    private static int set(CommandSourceStack source, String rawFaction, int value, ServerPlayer player) {
        Faction faction = Faction.byId(rawFaction);
        if (faction == null) {
            return unknownFaction(source, rawFaction);
        }
        int result = FactionData.get(source.getServer()).setScore(scope(player), faction, value);
        TrustTier tier = TrustTier.fromScore(result);
        source.sendSuccess(() -> Component.literal(
                faction.displayName() + ": " + result + " [" + tier.displayName() + "]"), true);
        return 1;
    }

    private static int add(CommandSourceStack source, String rawFaction, int delta, ServerPlayer player) {
        Faction faction = Faction.byId(rawFaction);
        if (faction == null) {
            return unknownFaction(source, rawFaction);
        }
        int result = FactionData.get(source.getServer()).addScore(scope(player), faction, delta);
        TrustTier tier = TrustTier.fromScore(result);
        source.sendSuccess(() -> Component.literal(
                faction.displayName() + ": " + result + " [" + tier.displayName() + "]"), true);
        return 1;
    }

    private static String scope(ServerPlayer player) {
        return player == null ? FactionData.DEFAULT_SCOPE : player.getStringUUID();
    }

    private static int unknownFaction(CommandSourceStack source, String raw) {
        source.sendFailure(Component.literal("Неизвестная фракция: " + raw
                + ". Доступны: oplot, kordon, stervyatniki, black_dawn."));
        return 0;
    }
}
