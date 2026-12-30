package dev.zombieworld.vault;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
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
    public static final ForgeConfigSpec CONFIG;
    private static final ForgeConfigSpec.IntValue DEFAULT_RESPAWN;
    private static final SimpleCommandExceptionType NO_TARGET =
            new SimpleCommandExceptionType(Component.translatable("message.zombieworld.vault.no_target"));

    static {
        var builder = new ForgeConfigSpec.Builder();
        DEFAULT_RESPAWN = builder.comment("Game minutes before an opened vault relocks. Zero disables automatic relocking.")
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
            for (BlockPos pos : data.due(level.getGameTime())) {
                if (level.hasChunkAt(pos)) {
                    if (level.getBlockState(pos).getBlock() instanceof VaultCrateBlock) {
                        relockIfDue(level, pos);
                    } else {
                        data.remove(pos);
                    }
                }
            }
        }
    }

    public static void relockIfDue(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof VaultCrateBlock) || state.getValue(VaultCrateBlock.LOCKED)) {
            return;
        }
        long relockAt = VaultData.get(level).get(pos).relockAt();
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
        for (VaultTier tier : VaultTier.values()) {
            set.then(Commands.literal(tier.getSerializedName())
                    .executes(ctx -> set(ctx.getSource(), tier, null))
                    .then(Commands.argument("respawn_minutes", IntegerArgumentType.integer(0, MAX_MINUTES))
                            .executes(ctx -> set(ctx.getSource(), tier,
                                    IntegerArgumentType.getInteger(ctx, "respawn_minutes")))));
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
                .then(set));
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
