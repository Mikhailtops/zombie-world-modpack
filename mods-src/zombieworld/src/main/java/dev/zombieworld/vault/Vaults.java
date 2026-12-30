package dev.zombieworld.vault;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.zombieworld.blocks.ModBlocks;
import dev.zombieworld.blocks.VaultCrateBlock;
import dev.zombieworld.blocks.VaultCrateBlockEntity;
import dev.zombieworld.blocks.VaultTier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;

public final class Vaults {
    private static final int MAX_MINUTES = 525600;
    private static final long EMPTY_GRACE = 1200;
    public static final ForgeConfigSpec CONFIG;
    private static final ForgeConfigSpec.IntValue DEFAULT_RESPAWN;
    private static final SimpleCommandExceptionType NO_TARGET =
            new SimpleCommandExceptionType(Component.translatable("message.zombieworld.vault.no_target"));

    static {
        var builder = new ForgeConfigSpec.Builder();
        DEFAULT_RESPAWN = builder.comment("Game minutes before a vault relocks in place or respawns after rotation.",
                        "Zero disables relocking in place and skips the respawn delay on rotation.")
                .defineInRange("defaultRespawnMinutes", 120, 0, MAX_MINUTES);
        CONFIG = builder.build();
    }

    private record Target(ServerLevel level, BlockPos pos) {
        BlockState state() {
            return level.getBlockState(pos);
        }
    }

    private Vaults() {}

    static int defaultRespawnMinutes() {
        return DEFAULT_RESPAWN.get();
    }

    public static boolean unlock(ServerLevel level, BlockPos pos, Player player) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof VaultCrateBlock)
                || !(level.getBlockEntity(pos) instanceof VaultCrateBlockEntity crate)) {
            return false;
        }
        if (!state.getValue(VaultCrateBlock.LOCKED)) {
            return true;
        }
        var table = level.getServer().getLootData().getLootTable(state.getValue(VaultCrateBlock.TIER).lootTable());
        if (table == LootTable.EMPTY) {
            return false;
        }
        var loot = new SimpleContainer(crate.getContainerSize());
        table.fill(loot, new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withOptionalParameter(LootContextParams.THIS_ENTITY, player)
                .create(LootContextParamSets.CHEST), level.random.nextLong());
        if (!level.setBlock(pos, state.setValue(VaultCrateBlock.LOCKED, false), Block.UPDATE_ALL)) {
            return false;
        }
        for (int i = 0; i < loot.getContainerSize(); i++) {
            crate.setItem(i, loot.getItem(i));
        }
        schedule(level, pos, VaultData.get(level).get(pos).respawnMinutes());
        level.playSound(null, pos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1.0f, 0.9f);
        return true;
    }

    private static void schedule(ServerLevel level, BlockPos pos, int minutes) {
        long relockAt = minutes == 0 ? 0 : level.getGameTime() + minutes * 1200L;
        VaultData.get(level).put(pos, new VaultData.Entry(minutes, relockAt));
    }

    public static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % 20 != 0) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            var data = VaultData.get(level);
            for (BlockPos pos : data.monitored()) {
                if (!level.hasChunkAt(pos)) {
                    continue;
                }
                BlockState state = level.getBlockState(pos);
                if (!(state.getBlock() instanceof VaultCrateBlock)) {
                    data.remove(pos);
                } else if (!state.getValue(VaultCrateBlock.LOCKED)) {
                    VaultTier tier = state.getValue(VaultCrateBlock.TIER);
                    if (data.hasPool(tier)) {
                        scheduleRotationWhenEmpty(level, data, pos, tier);
                    } else {
                        relockIfDue(level, pos);
                    }
                }
            }
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            var data = VaultData.get(level);
            for (VaultData.Rotation rotation : data.dueRotations(level.getGameTime())) {
                respawn(level, data, rotation);
            }
        }
    }

    private static void scheduleRotationWhenEmpty(ServerLevel level, VaultData data, BlockPos pos, VaultTier tier) {
        if (!(level.getBlockEntity(pos) instanceof VaultCrateBlockEntity crate)) {
            return;
        }
        var entry = data.get(pos);
        long now = level.getGameTime();
        if (!crate.isEmpty()) {
            if (entry.emptySince() >= 0) {
                data.put(pos, new VaultData.Entry(entry.respawnMinutes(), entry.relockAt()));
            }
        } else if (entry.emptySince() < 0) {
            data.put(pos, new VaultData.Entry(entry.respawnMinutes(), entry.relockAt(), now));
        } else if (now - entry.emptySince() >= EMPTY_GRACE && level.removeBlock(pos, false)) {
            data.enqueue(new VaultData.Rotation(tier, pos, entry.respawnMinutes(), now + entry.respawnMinutes() * 1200L));
        }
    }

    private static int activeLimit(VaultTier tier) {
        return switch (tier) {
            case GREEN -> 4;
            case BLUE -> 3;
            case RED -> 2;
        };
    }

    private static void respawn(ServerLevel level, VaultData data, VaultData.Rotation rotation) {
        VaultTier tier = rotation.tier();
        long active = 0;
        for (ServerLevel world : level.getServer().getAllLevels()) {
            active += VaultData.get(world).activeCount(tier);
        }
        if (active >= activeLimit(tier)) {
            return;
        }
        var candidates = data.points().entrySet().stream()
                .filter(entry -> entry.getValue() == tier)
                .map(java.util.Map.Entry::getKey)
                .filter(pos -> !pos.equals(rotation.previous()) && level.hasChunkAt(pos) && level.isEmptyBlock(pos))
                .toList();
        if (!candidates.isEmpty()) {
            BlockPos pos = candidates.get(level.random.nextInt(candidates.size()));
            BlockState state = ModBlocks.VAULT_CRATE.get().defaultBlockState().setValue(VaultCrateBlock.TIER, tier);
            if (level.setBlock(pos, state, Block.UPDATE_ALL)) {
                data.trackPlacement(pos, tier);
                data.put(pos, new VaultData.Entry(rotation.minutes(), 0));
                data.finish(rotation);
            }
        }
    }

    public static void trackPoolPlacement(ServerLevel level, BlockPos pos, VaultTier tier) {
        VaultData.get(level).trackPlacement(pos, tier);
    }

    public static void relockIfDue(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof VaultCrateBlock) || state.getValue(VaultCrateBlock.LOCKED)) {
            return;
        }
        var data = VaultData.get(level);
        if (data.hasPool(state.getValue(VaultCrateBlock.TIER))) {
            return;
        }
        long relockAt = data.get(pos).relockAt();
        if (relockAt > 0 && relockAt <= level.getGameTime()) {
            lock(level, pos, state);
        }
    }

    private static void lock(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getBlockEntity(pos) instanceof VaultCrateBlockEntity crate) {
            crate.clearContent();
        }
        level.setBlock(pos, state.setValue(VaultCrateBlock.LOCKED, true), Block.UPDATE_ALL);
        var data = VaultData.get(level);
        data.put(pos, new VaultData.Entry(data.get(pos).respawnMinutes(), 0));
    }

    public static void remove(ServerLevel level, BlockPos pos) {
        VaultData.get(level).remove(pos);
    }

    public static void protectBreak(BlockEvent.BreakEvent event) {
        BlockState state = event.getState();
        if (state.getBlock() instanceof VaultCrateBlock
                && state.getValue(VaultCrateBlock.LOCKED) && !event.getPlayer().isCreative()) {
            event.setCanceled(true);
        }
    }

    public static void register(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> set = Commands.literal("set");
        LiteralArgumentBuilder<CommandSourceStack> add = Commands.literal("add");
        for (VaultTier tier : VaultTier.values()) {
            set.then(Commands.literal(tier.getSerializedName())
                    .executes(ctx -> set(ctx.getSource(), tier, null))
                    .then(Commands.argument("respawn_minutes", IntegerArgumentType.integer(0, MAX_MINUTES))
                            .executes(ctx -> set(ctx.getSource(), tier,
                                    IntegerArgumentType.getInteger(ctx, "respawn_minutes")))));
            add.then(Commands.literal(tier.getSerializedName()).executes(ctx -> addPoint(ctx.getSource(), tier)));
        }
        event.getDispatcher().register(Commands.literal("zwvault").requires(source -> source.hasPermission(2))
                .then(Commands.literal("info").executes(ctx -> info(ctx.getSource())))
                .then(Commands.literal("lock").executes(ctx -> {
                    var target = target(ctx.getSource());
                    lock(target.level(), target.pos(), target.state());
                    return ok(ctx.getSource(), "message.zombieworld.vault.locked");
                }))
                .then(Commands.literal("unlock").executes(ctx -> {
                    var source = ctx.getSource();
                    var target = target(source);
                    if (!unlock(target.level(), target.pos(), source.getPlayer())) {
                        source.sendFailure(Component.translatable("message.zombieworld.vault.missing_loot"));
                        return 0;
                    }
                    return ok(source, "message.zombieworld.vault.unlocked");
                }))
                .then(set)
                .then(Commands.literal("pool").then(add)
                        .then(Commands.literal("list").executes(ctx -> listPoints(ctx.getSource())))
                        .then(Commands.literal("clear").executes(ctx -> clearPool(ctx.getSource())))));
    }

    private static int addPoint(CommandSourceStack source, VaultTier tier) {
        ServerLevel level = source.getLevel();
        BlockPos pos = BlockPos.containing(source.getPosition());
        if (!level.isInWorldBounds(pos) || !level.hasChunkAt(pos)) {
            source.sendFailure(Component.literal("Точка должна быть в загруженном чанке в пределах мира."));
            return 0;
        }
        BlockState state = level.getBlockState(pos);
        boolean sameVault = state.getBlock() instanceof VaultCrateBlock && state.getValue(VaultCrateBlock.TIER) == tier;
        if (!state.isAir() && !sameVault) {
            source.sendFailure(Component.literal("Точка должна быть пустой или содержать сейф выбранного тира."));
            return 0;
        }
        var data = VaultData.get(level);
        if (!data.addPoint(pos, tier)) {
            source.sendFailure(Component.literal("Эта точка уже есть в пуле."));
            return 0;
        }
        if (sameVault) {
            data.trackPlacement(pos, tier);
        }
        source.sendSuccess(() -> Component.literal("Точка " + tier.getSerializedName() + " добавлена " + pos.toShortString()), false);
        return 1;
    }

    private static int listPoints(CommandSourceStack source) {
        var data = VaultData.get(source.getLevel());
        var points = data.points();
        source.sendSuccess(() -> Component.literal("Точек в пуле этого измерения — " + points.size()), false);
        for (VaultTier tier : VaultTier.values()) {
            String coordinates = points.entrySet().stream().filter(entry -> entry.getValue() == tier)
                    .map(entry -> entry.getKey().toShortString()).sorted()
                    .collect(java.util.stream.Collectors.joining(" | "));
            source.sendSuccess(() -> Component.literal(tier.getSerializedName() + " (активных здесь "
                    + data.activeCount(tier) + ", общий лимит " + activeLimit(tier) + ") — " + coordinates), false);
        }
        return points.size();
    }

    private static int clearPool(CommandSourceStack source) {
        int count = VaultData.get(source.getLevel()).clearPool();
        source.sendSuccess(() -> Component.literal("Пул текущего измерения очищен. Удалено точек — " + count), false);
        return count;
    }

    private static Target target(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        ServerLevel level = player.serverLevel();
        if (player.pick(8, 1, false) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && level.getBlockState(hit.getBlockPos()).getBlock() instanceof VaultCrateBlock) {
            relockIfDue(level, hit.getBlockPos());
            return new Target(level, hit.getBlockPos());
        }
        throw NO_TARGET.create();
    }

    private static int info(CommandSourceStack source) throws CommandSyntaxException {
        var target = target(source);
        var entry = VaultData.get(target.level()).get(target.pos());
        var state = Component.translatable(target.state().getValue(VaultCrateBlock.LOCKED)
                ? "message.zombieworld.vault.locked" : "message.zombieworld.vault.unlocked");
        if (VaultData.get(target.level()).hasPool(target.state().getValue(VaultCrateBlock.TIER))) {
            source.sendSuccess(() -> Component.literal("Сейф участвует в ротации. Задержка нового спавна — "
                    + entry.respawnMinutes() + " мин."), false);
            return 1;
        }
        long remaining = Math.max(0, entry.relockAt() - target.level().getGameTime());
        return ok(source, "message.zombieworld.vault.info",
                state, target.state().getValue(VaultCrateBlock.TIER).keycard().getDescription(),
                entry.respawnMinutes(), (remaining + 19) / 20);
    }

    private static int set(CommandSourceStack source, VaultTier tier, Integer requestedMinutes) throws CommandSyntaxException {
        var target = target(source);
        int minutes = requestedMinutes == null ? VaultData.get(target.level()).get(target.pos()).respawnMinutes()
                : requestedMinutes;
        var state = target.state().setValue(VaultCrateBlock.TIER, tier);
        target.level().setBlock(target.pos(), state, Block.UPDATE_ALL);
        trackPoolPlacement(target.level(), target.pos(), tier);
        if (state.getValue(VaultCrateBlock.LOCKED)) {
            VaultData.get(target.level()).put(target.pos(), new VaultData.Entry(minutes, 0));
        } else {
            schedule(target.level(), target.pos(), minutes);
        }
        return ok(source, "message.zombieworld.vault.changed", tier.keycard().getDescription(), minutes);
    }

    private static int ok(CommandSourceStack source, String key, Object... args) {
        source.sendSuccess(() -> Component.translatable(key, args), false);
        return 1;
    }
}
