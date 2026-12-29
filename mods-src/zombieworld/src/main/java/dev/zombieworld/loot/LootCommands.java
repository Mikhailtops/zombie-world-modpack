package dev.zombieworld.loot;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.BlockHitResult;

final class LootCommands {
    private static final SimpleCommandExceptionType NO_CONTAINER =
            new SimpleCommandExceptionType(Component.literal("Look at a block container within 8 blocks."));

    private record Selection(ServerPlayer player, LootContainers.Target target, LootData data) {
        ServerLevel level() {
            return player.serverLevel();
        }

        LootData.Location location() {
            return LootData.Location.at(level(), target.pos());
        }
    }

    private record Options(long cooldown, LootMark.Rarity rarity, String name) {}

    private LootCommands() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, LootEvents loot) {
        dispatcher.register(Commands.literal("zwloot")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("mark")
                        .then(Commands.argument("pool", ResourceLocationArgument.id())
                                .executes(ctx -> mark(ctx.getSource(), loot,
                                        ResourceLocationArgument.getId(ctx, "pool"), ""))
                                .then(Commands.argument("options", StringArgumentType.greedyString())
                                        .executes(ctx -> mark(ctx.getSource(), loot,
                                                ResourceLocationArgument.getId(ctx, "pool"),
                                                StringArgumentType.getString(ctx, "options"))))))
                .then(Commands.literal("info").executes(ctx -> info(ctx.getSource(), loot)))
                .then(Commands.literal("force").executes(ctx -> force(ctx.getSource(), loot)))
                .then(Commands.literal("unmark").executes(ctx -> unmark(ctx.getSource()))));
    }

    private static Selection select(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (player.pick(8.0, 1.0f, false) instanceof BlockHitResult hit
                && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            var target = LootContainers.at(player.serverLevel(), hit.getBlockPos());
            if (target != null) {
                return new Selection(player, target, LootData.get(player.serverLevel()));
            }
        }
        throw NO_CONTAINER.create();
    }

    private static int mark(CommandSourceStack source, LootEvents loot, ResourceLocation pool, String arguments)
            throws CommandSyntaxException {
        Selection selection = select(source);
        String protectedBy = loot.protection(selection.level(), selection.data(), selection.target());
        if (!protectedBy.isEmpty()) {
            return failure(source, "Cannot mark this container: " + protectedBy + ".");
        }
        if (CityLoot.table(selection.level(), pool) == LootTable.EMPTY) {
            return failure(source, "Unknown or empty loot table: " + pool);
        }
        Options options;
        try {
            options = parseOptions(arguments, loot.defaultCooldown());
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return failure(source, "Expected [cooldown in ticks or m/h/d] [common|rare|military] [name].");
        }
        var previous = selection.data().markAt(selection.location());
        long lastRefill = previous == null ? LootMark.NEVER_FILLED : previous.lastRefillGameTime();
        selection.data().put(selection.location(), new LootMark(pool, options.cooldown(), lastRefill,
                options.rarity(), options.name(), true));
        return success(source, "Locked loot pool " + pool + " at " + selection.target().pos().toShortString() + ".");
    }

    private static Options parseOptions(String arguments, long defaultCooldown) {
        long cooldown = defaultCooldown;
        var rarity = LootMark.Rarity.COMMON;
        String rest = arguments.strip();
        String[] parts = rest.split("\\s+", 2);
        if (parts[0].matches("[0-9]+[A-Za-z]?")) {
            cooldown = LootConfig.parseDuration(parts[0]);
            rest = parts.length == 2 ? parts[1] : "";
            parts = rest.split("\\s+", 2);
        }
        String first = parts[0].toLowerCase(Locale.ROOT);
        boolean namedRarity = first.startsWith("rarity=");
        String candidate = namedRarity ? first.substring("rarity=".length()) : first;
        if (namedRarity || candidate.equals("common") || candidate.equals("rare") || candidate.equals("military")) {
            rarity = LootMark.Rarity.valueOf(candidate.toUpperCase(Locale.ROOT));
            rest = parts.length == 2 ? parts[1] : "";
        }
        if (rest.length() > 128) {
            throw new IllegalArgumentException("Container name is too long.");
        }
        return new Options(cooldown, rarity, rest);
    }

    private static int info(CommandSourceStack source, LootEvents loot) throws CommandSyntaxException {
        Selection selection = select(source);
        String protectedBy = loot.protection(selection.level(), selection.data(), selection.target());
        String protection = protectedBy.isEmpty() ? "none" : protectedBy;
        var mark = selection.data().markAt(selection.location());
        if (mark == null) {
            return success(source, "Pool: unmarked | Status: " + loot.skipReason(selection.level(), selection.data(), selection.target())
                    + " | Name: " + displayName(selection, "")
                    + " | Protection: " + protection);
        }
        long remaining = mark.remaining(selection.level().getGameTime());
        return success(source, "Pool: " + mark.pool() + (mark.lockedPool() ? " (locked)" : " (auto)")
                + " | Rarity: " + mark.rarity().id() + " | Name: " + displayName(selection, mark.customName())
                + " | Timer: " + (remaining == 0 ? "ready" : remaining + " ticks")
                + " | Protection: " + protection);
    }

    private static String displayName(Selection selection, String markName) {
        String name = markName.isEmpty() ? selection.target().customName() : markName;
        return name.isEmpty() ? "none" : name;
    }

    private static int force(CommandSourceStack source, LootEvents loot) throws CommandSyntaxException {
        Selection selection = select(source);
        String protectedBy = loot.protection(selection.level(), selection.data(), selection.target());
        if (!protectedBy.isEmpty()) {
            return failure(source, "Cannot refill this container: " + protectedBy + ".");
        }
        var mark = selection.data().markAt(selection.location());
        if (mark == null) {
            return failure(source, "This container has no loot mark.");
        }
        return switch (loot.refill(selection.level(), selection.data(), selection.target(), mark, selection.player(), false)) {
            case FILLED -> success(source, "Refilled from " + mark.pool() + ".");
            case OCCUPIED -> failure(source, "The container is occupied and clearBeforeRefill is false.");
            case MISSING_POOL -> failure(source, "The configured loot pool is unavailable: " + mark.pool());
            case FAILED -> failure(source, "The loot pool could not be applied.");
        };
    }

    private static int unmark(CommandSourceStack source) throws CommandSyntaxException {
        Selection selection = select(source);
        return selection.data().unmark(selection.location()) ? success(source, "Removed the loot mark.")
                : failure(source, "This container has no loot mark.");
    }

    private static int success(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int failure(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }
}
