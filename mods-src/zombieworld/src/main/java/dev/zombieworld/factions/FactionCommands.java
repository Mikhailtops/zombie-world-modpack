package dev.zombieworld.factions;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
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
                                                IntegerArgumentType.getInteger(ctx, "value"))))))
                .then(Commands.literal("add")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.argument("faction", StringArgumentType.word())
                                .suggests(FACTIONS)
                                .then(Commands.argument("delta", IntegerArgumentType.integer(-200, 200))
                                        .executes(ctx -> add(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "faction"),
                                                IntegerArgumentType.getInteger(ctx, "delta")))))));
    }

    private static int list(CommandSourceStack source) {
        FactionData data = FactionData.get(source.getServer());
        StringBuilder sb = new StringBuilder("Репутация фракций:");
        for (Faction faction : Faction.values()) {
            int score = data.getScore(faction);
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
        int score = FactionData.get(source.getServer()).getScore(faction);
        TrustTier tier = TrustTier.fromScore(score);
        source.sendSuccess(() -> Component.literal(
                faction.displayName() + " (" + faction.id() + "): " + score + " [" + tier.displayName() + "]"), false);
        return 1;
    }

    private static int set(CommandSourceStack source, String rawFaction, int value) {
        Faction faction = Faction.byId(rawFaction);
        if (faction == null) {
            return unknownFaction(source, rawFaction);
        }
        int result = FactionData.get(source.getServer()).setScore(faction, value);
        TrustTier tier = TrustTier.fromScore(result);
        source.sendSuccess(() -> Component.literal(
                faction.displayName() + ": " + result + " [" + tier.displayName() + "]"), true);
        return 1;
    }

    private static int add(CommandSourceStack source, String rawFaction, int delta) {
        Faction faction = Faction.byId(rawFaction);
        if (faction == null) {
            return unknownFaction(source, rawFaction);
        }
        int result = FactionData.get(source.getServer()).addScore(faction, delta);
        TrustTier tier = TrustTier.fromScore(result);
        source.sendSuccess(() -> Component.literal(
                faction.displayName() + ": " + result + " [" + tier.displayName() + "]"), true);
        return 1;
    }

    private static int unknownFaction(CommandSourceStack source, String raw) {
        source.sendFailure(Component.literal("Неизвестная фракция: " + raw
                + ". Доступны: oplot, kordon, stervyatniki, black_dawn."));
        return 0;
    }
}
