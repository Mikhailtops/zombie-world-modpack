package dev.zombieworld.events;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

final class EventCommands {
    private static final SuggestionProvider<CommandSourceStack> EVENT_TYPES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(java.util.Arrays.stream(EventType.values()).map(EventType::id), builder);
    private static final SuggestionProvider<CommandSourceStack> EVENT_CLASSES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(new String[]{"c1", "c2", "c3", "c4"}, builder);

    private EventCommands() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, EventManager manager) {
        dispatcher.register(Commands.literal("zwevent")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("list").executes(ctx -> list(ctx.getSource(), manager)))
                .then(Commands.literal("reload").executes(ctx -> {
                    manager.reloadConfig();
                    return ok(ctx.getSource(), "Конфиг событий перезагружен.");
                }))
                .then(Commands.literal("toggle")
                        .then(Commands.literal("on").executes(ctx -> toggle(ctx.getSource(), true)))
                        .then(Commands.literal("off").executes(ctx -> toggle(ctx.getSource(), false))))
                .then(Commands.literal("stop")
                        .then(Commands.literal("all").executes(ctx -> stopAll(ctx.getSource(), manager)))
                        .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                .executes(ctx -> stopOne(ctx.getSource(), manager, IntegerArgumentType.getInteger(ctx, "id")))))
                .then(Commands.literal("start")
                        .then(Commands.argument("type", StringArgumentType.word())
                                .suggests(EVENT_TYPES)
                                .executes(ctx -> start(ctx.getSource(), manager,
                                        StringArgumentType.getString(ctx, "type"), false, false, null))
                                .then(Commands.literal("now").executes(ctx -> start(ctx.getSource(), manager,
                                        StringArgumentType.getString(ctx, "type"), true, false, null)))
                                .then(Commands.literal("here").executes(ctx -> start(ctx.getSource(), manager,
                                        StringArgumentType.getString(ctx, "type"), true, true, null))
                                        .then(Commands.argument("eventClass", StringArgumentType.word())
                                                .suggests(EVENT_CLASSES)
                                                .executes(ctx -> start(ctx.getSource(), manager,
                                                        StringArgumentType.getString(ctx, "type"), true, true,
                                                        StringArgumentType.getString(ctx, "eventClass"))))))));
    }

    private static int list(CommandSourceStack source, EventManager manager) {
        EventData data = EventData.get(source.getServer());
        long now = source.getServer().overworld().getGameTime();
        long untilNext = Math.max(0, data.nextAutoGameTime() - now) / 1200L;
        StringBuilder sb = new StringBuilder("Автоивенты: ")
                .append(manager.config().enabled() && data.isAutoEnabled() ? "ВКЛ" : "ВЫКЛ")
                .append(" (следующий через ~").append(untilNext).append(" мин)");
        if (data.active().isEmpty()) {
            sb.append("\nАктивных событий нет.");
        } else {
            for (EventData.ActiveEvent ev : data.active()) {
                sb.append("\n- ").append(ev.label())
                        .append(" [").append(ev.phase).append("] ")
                        .append(ev.pos.getX()).append(' ').append(ev.pos.getY()).append(' ').append(ev.pos.getZ());
            }
        }
        return ok(source, sb.toString());
    }

    private static int start(CommandSourceStack source, EventManager manager,
                             String rawType, boolean immediate, boolean here, String rawClass) {
        EventType type = EventType.byId(rawType);
        if (type == null) {
            source.sendFailure(Component.literal("Неизвестное событие: " + rawType + ". Доступны: airdrop, convoy, sos, wave, skirmish, horde."));
            return 0;
        }
        EventClass requested = EventClass.byId(rawClass);
        if (rawClass != null && requested == null) {
            source.sendFailure(Component.literal("Неизвестный класс события. Доступны: c1, c2, c3, c4."));
            return 0;
        }
        ServerPlayer anchor = source.getEntity() instanceof ServerPlayer sp ? sp : null;
        var ev = manager.startEvent(source.getServer(), type, anchor, immediate, here, requested);
        if (ev == null) {
            source.sendFailure(Component.literal("Не удалось найти безопасную точку в zombieworld:city (вне приватов OPAC)."));
            return 0;
        }
        return ok(source, "Запущено событие «" + ev.label() + "» в "
                + ev.pos.getX() + " " + ev.pos.getY() + " " + ev.pos.getZ()
                + (immediate ? " [сразу]." : " [предупреждение]."));
    }

    private static int stopAll(CommandSourceStack source, EventManager manager) {
        EventData data = EventData.get(source.getServer());
        var stopped = java.util.List.copyOf(data.active());
        int count = stopped.size();
        data.active().clear();
        data.markDirty();
        manager.onEventsStopped(source.getServer(), stopped);
        return ok(source, "Остановлено событий: " + count + ".");
    }

    private static int stopOne(CommandSourceStack source, EventManager manager, int id) {
        EventData data = EventData.get(source.getServer());
        var match = data.active().stream().filter(e -> e.id == id).findFirst().orElse(null);
        if (match == null) {
            source.sendFailure(Component.literal("Событие #" + id + " не найдено."));
            return 0;
        }
        data.remove(match);
        manager.onEventsStopped(source.getServer(), java.util.List.of(match));
        return ok(source, "Событие #" + id + " остановлено.");
    }

    private static int toggle(CommandSourceStack source, boolean enabled) {
        EventData.get(source.getServer()).setAutoEnabled(enabled);
        return ok(source, "Автоивенты: " + (enabled ? "ВКЛ" : "ВЫКЛ") + ".");
    }

    private static int ok(CommandSourceStack source, String msg) {
        source.sendSuccess(() -> Component.literal(msg), true);
        return 1;
    }
}
