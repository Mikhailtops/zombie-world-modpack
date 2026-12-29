package dev.zombieworld.audit;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.rcon.RconConsoleSource;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent.PlayerChangeGameModeEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.slf4j.Logger;

public final class AuditEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> SENSITIVE = Set.of("gamemode", "give", "op", "deop", "tp", "effect", "summon",
            "enchant", "xp", "time", "weather", "kill", "fill", "setblock");
    // Forge 1.20.1 has no public accessor for the CommandSource. The actual source distinguishes RCON
    // and dedicated console from entity-less sources such as command blocks and functions.
    private static final Field COMMAND_SOURCE = ObfuscationReflectionHelper.findField(CommandSourceStack.class, "f_81288_");

    private MinecraftServer activeServer;
    private AuditDelivery delivery;

    public void registerCommands(RegisterCommandsEvent event) {
        if (event.getCommandSelection() != Commands.CommandSelection.DEDICATED) {
            return;
        }
        event.getDispatcher().register(Commands.literal("zwaudit")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("status").executes(context -> status(context.getSource())))
                .then(Commands.literal("test").executes(context -> test(context.getSource())))
                .then(Commands.literal("set")
                        .requires(AuditEvents::isConsoleOrRcon)
                        .then(Commands.argument("destination", StringArgumentType.greedyString())
                                .executes(context -> configure(context.getSource(),
                                        StringArgumentType.getString(context, "destination"))))));
    }

    public void serverStarted(ServerStartedEvent event) {
        if (!event.getServer().isDedicatedServer()) {
            return;
        }
        AuditDestination target = null;
        try {
            target = AuditConfig.load();
        } catch (IOException | RuntimeException invalid) {
            LOGGER.warn("Zombie World audit configuration could not be loaded. Check zombieworld-audit.json or use /zwaudit set.");
        }
        activeServer = event.getServer();
        delivery = new AuditDelivery(target);
        delivery.publish("Dedicated server started.");
    }

    public void serverStopping(ServerStoppingEvent event) {
        if (event.getServer() == activeServer && delivery != null) {
            delivery.stop();
            delivery = null;
            activeServer = null;
        }
    }

    public void command(CommandEvent event) {
        var context = event.getParseResults().getContext();
        CommandSourceStack source = context.getSource();
        if (source.getServer() != activeServer || delivery == null) {
            return;
        }
        var names = new LinkedHashSet<String>();
        for (var parsed = context; parsed != null; parsed = parsed.getChild()) {
            for (var node : parsed.getNodes()) {
                if (node.getNode() instanceof LiteralCommandNode<?> literal) {
                    String name = literal.getLiteral();
                    name = name.substring(name.lastIndexOf(':') + 1);
                    name = switch (name) {
                        case "teleport" -> "tp";
                        case "experience" -> "xp";
                        default -> name;
                    };
                    if (SENSITIVE.contains(name)) {
                        names.add("/" + name);
                    }
                }
            }
        }
        if (!names.isEmpty()) {
            delivery.publish("Command from " + actor(source) + ": " + String.join(", ", names));
        }
    }

    public void gameModeChanged(PlayerChangeGameModeEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() == activeServer && delivery != null) {
            delivery.publish("Game mode for " + player.getGameProfile().getName() + ": "
                    + event.getCurrentGameMode().getName() + " -> " + event.getNewGameMode().getName());
        }
    }

    private int status(CommandSourceStack source) {
        String message = delivery == null ? "Audit delivery is unavailable." : delivery.status();
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private int test(CommandSourceStack source) {
        if (delivery == null || !delivery.publish("Test requested by " + actor(source) + ".")) {
            source.sendFailure(Component.literal("Audit test was not queued. Check /zwaudit status."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Audit test queued. See /zwaudit status for the result."), false);
        return 1;
    }

    private int configure(CommandSourceStack source, String input) {
        if (!source.hasPermission(4) || !isConsoleOrRcon(source)) {
            source.sendFailure(Component.literal("Audit configuration requires the dedicated console or RCON."));
            return 0;
        }
        if (delivery == null) {
            source.sendFailure(Component.literal("Audit delivery is unavailable."));
            return 0;
        }
        String[] args = input.trim().split("\\s+", 3);
        if (args.length > 2 || input.length() > 512) {
            return invalidDestination(source);
        }
        String chatId = args.length == 2 ? args[1] : null;
        AuditDestination target;
        try {
            target = AuditDestination.parse(args[0], chatId);
        } catch (IllegalArgumentException badInput) {
            return invalidDestination(source);
        }
        try {
            AuditConfig.save(args[0], chatId);
        } catch (IOException | RuntimeException failed) {
            source.sendFailure(Component.literal("Could not save the audit configuration."));
            return 0;
        }
        delivery.configure(target);
        source.sendSuccess(() -> Component.literal(target.platform() + " destination saved."), false);
        return 1;
    }

    private static int invalidDestination(CommandSourceStack source) {
        source.sendFailure(Component.literal("Use a discord.com webhook or a Telegram bot token followed by its chat ID."));
        return 0;
    }

    private static boolean isConsoleOrRcon(CommandSourceStack source) {
        if (source.getEntity() != null) {
            return false;
        }
        Object sender = sender(source);
        return sender instanceof DedicatedServer || sender instanceof RconConsoleSource;
    }

    private static Object sender(CommandSourceStack source) {
        try {
            return COMMAND_SOURCE.get(source);
        } catch (IllegalAccessException inaccessible) {
            throw new IllegalStateException("Zombie World could not inspect the command sender.", inaccessible);
        }
    }

    private static String actor(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer player) {
            return player.getGameProfile().getName();
        }
        Object sender = sender(source);
        if (sender instanceof RconConsoleSource) {
            return "RCON";
        }
        if (sender instanceof DedicatedServer) {
            return "console";
        }
        return "automation";
    }
}
