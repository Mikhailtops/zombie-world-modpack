package dev.zombieworld.zones;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

final class ZoneCommands {
    private static final SuggestionProvider<CommandSourceStack> TIERS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(new String[]{"safe", "t1", "t2", "t3"}, builder);

    private ZoneCommands() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, ZoneManager manager) {
        dispatcher.register(Commands.literal("zwzone")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("info").executes(ctx -> info(ctx.getSource(), manager)))
                .then(Commands.literal("list").executes(ctx -> list(ctx.getSource(), manager)))
                .then(Commands.literal("reload").executes(ctx -> {
                    manager.reloadConfig(ctx.getSource().getServer());
                    return ok(ctx.getSource(), "Конфиг зон перезагружен и отправлен клиентам.");
                }))
                .then(Commands.literal("pos1").executes(ctx -> setCorner(ctx.getSource(), manager, true)))
                .then(Commands.literal("pos2").executes(ctx -> setCorner(ctx.getSource(), manager, false)))
                .then(Commands.literal("box")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("tier", StringArgumentType.word())
                                        .suggests(TIERS)
                                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                                .executes(ctx -> createBox(ctx.getSource(), manager,
                                                        StringArgumentType.getString(ctx, "id"),
                                                        StringArgumentType.getString(ctx, "tier"),
                                                        StringArgumentType.getString(ctx, "name")))))))
                .then(Commands.literal("circle")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("tier", StringArgumentType.word())
                                        .suggests(TIERS)
                                        .then(Commands.argument("radius", IntegerArgumentType.integer(8, 2500))
                                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                                        .executes(ctx -> createCircle(ctx.getSource(), manager,
                                                                StringArgumentType.getString(ctx, "id"),
                                                                StringArgumentType.getString(ctx, "tier"),
                                                                IntegerArgumentType.getInteger(ctx, "radius"),
                                                                StringArgumentType.getString(ctx, "name"))))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(ctx -> delete(ctx.getSource(), manager,
                                        StringArgumentType.getString(ctx, "id"))))));
    }

    private static int setCorner(CommandSourceStack source, ZoneManager manager, boolean first) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("Команду можно выполнить только игроком."));
            return 0;
        }
        BlockPos pos = player.blockPosition();
        if (first) {
            manager.setPos1(player.getUUID(), pos);
        } else {
            manager.setPos2(player.getUUID(), pos);
        }
        return ok(source, "Точка " + (first ? "pos1" : "pos2") + " установлена: "
                + pos.getX() + " " + pos.getZ());
    }

    private static int createBox(CommandSourceStack source, ZoneManager manager,
                                 String rawId, String rawTier, String name) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("Команду можно выполнить только игроком."));
            return 0;
        }
        ZoneTier tier = ZoneTier.byId(rawTier);
        if (tier == null) {
            source.sendFailure(Component.literal("Неизвестный уровень: " + rawTier + ". Доступны: safe, t1, t2, t3."));
            return 0;
        }
        BlockPos p1 = manager.getPos1(player.getUUID());
        BlockPos p2 = manager.getPos2(player.getUUID());
        if (p1 == null || p2 == null) {
            source.sendFailure(Component.literal("Сначала задай /zwzone pos1 и /zwzone pos2."));
            return 0;
        }
        int minX = Math.min(p1.getX(), p2.getX());
        int maxX = Math.max(p1.getX(), p2.getX());
        int minZ = Math.min(p1.getZ(), p2.getZ());
        int maxZ = Math.max(p1.getZ(), p2.getZ());
        String id = rawId.toLowerCase(Locale.ROOT);
        ZoneData.ZoneEntry entry = new ZoneData.ZoneEntry(
                id, name.trim(), tier, ZoneData.Shape.BOX, minX, maxX, minZ, maxZ,
                (minX + maxX) / 2, (minZ + maxZ) / 2, 0);
        ZoneData.get(source.getServer()).put(entry);
        manager.syncAll(source.getServer());
        return ok(source, "Зона '" + entry.name() + "' (" + id + ", " + tier.displayName()
                + ") создана: X[" + minX + ".." + maxX + "] Z[" + minZ + ".." + maxZ + "].");
    }

    private static int createCircle(CommandSourceStack source, ZoneManager manager,
                                    String rawId, String rawTier, int radius, String name) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("Команду можно выполнить только игроком."));
            return 0;
        }
        ZoneTier tier = ZoneTier.byId(rawTier);
        if (tier == null) {
            source.sendFailure(Component.literal("Неизвестный уровень: " + rawTier + ". Доступны: safe, t1, t2, t3."));
            return 0;
        }
        BlockPos c = player.blockPosition();
        String id = rawId.toLowerCase(Locale.ROOT);
        ZoneData.ZoneEntry entry = new ZoneData.ZoneEntry(
                id, name.trim(), tier, ZoneData.Shape.CIRCLE,
                c.getX() - radius, c.getX() + radius, c.getZ() - radius, c.getZ() + radius,
                c.getX(), c.getZ(), radius);
        ZoneData.get(source.getServer()).put(entry);
        manager.syncAll(source.getServer());
        return ok(source, "Круглая зона '" + entry.name() + "' (" + id + ", " + tier.displayName()
                + ") создана: центр " + c.getX() + " " + c.getZ() + ", радиус " + radius + ".");
    }

    private static int delete(CommandSourceStack source, ZoneManager manager, String rawId) {
        if (!ZoneData.get(source.getServer()).remove(rawId)) {
            source.sendFailure(Component.literal("Зона '" + rawId + "' не найдена."));
            return 0;
        }
        manager.syncAll(source.getServer());
        return ok(source, "Зона '" + rawId + "' удалена.");
    }

    private static int info(CommandSourceStack source, ZoneManager manager) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("Команду можно выполнить только игроком."));
            return 0;
        }
        var z = manager.resolve(source.getServer(), player.getBlockX(), player.getBlockZ());
        return ok(source, "Текущая зона: " + z.tier().chatColor() + z.name()
                + " §7[" + z.tier().displayName() + (z.manual() ? ", ручная]" : ", кольцо]"));
    }

    private static int list(CommandSourceStack source, ZoneManager manager) {
        ZoneConfig cfg = manager.config();
        StringBuilder sb = new StringBuilder("Кольца от (")
                .append(cfg.centerX()).append(", ").append(cfg.centerZ()).append("): ")
                .append("T1 ≤ ").append(cfg.t1Radius())
                .append("м | T2 ≤ ").append(cfg.t2Radius())
                .append("м | T3 > ").append(cfg.t2Radius()).append('м');
        var all = ZoneData.get(source.getServer()).all();
        if (all.isEmpty()) {
            sb.append("\nРучных зон нет.");
        } else {
            for (ZoneData.ZoneEntry z : all) {
                sb.append("\n- ").append(z.id()).append(" [").append(z.tier().id()).append("] ")
                        .append(z.name()).append(z.shape() == ZoneData.Shape.CIRCLE
                                ? (" (круг r=" + z.radius() + " в " + z.centerX() + "," + z.centerZ() + ")")
                                : (" (бокс X[" + z.minX() + ".." + z.maxX() + "] Z[" + z.minZ() + ".." + z.maxZ() + "])"));
            }
        }
        return ok(source, sb.toString());
    }

    private static int ok(CommandSourceStack source, String msg) {
        source.sendSuccess(() -> Component.literal(msg), true);
        return 1;
    }
}
