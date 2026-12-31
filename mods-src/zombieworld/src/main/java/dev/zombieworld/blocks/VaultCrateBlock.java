package dev.zombieworld.blocks;

import dev.zombieworld.vault.Vaults;
import dev.zombieworld.skills.Skills;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

public final class VaultCrateBlock extends BaseEntityBlock {
    public static final BooleanProperty LOCKED = BooleanProperty.create("locked");
    public static final EnumProperty<VaultTier> TIER = EnumProperty.create("tier", VaultTier.class);

    public VaultCrateBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LOCKED, true).setValue(TIER, VaultTier.GREEN));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LOCKED, TIER);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new VaultCrateBlockEntity(pos, state);
    }

    @Override
    public float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        return state.getValue(LOCKED) && !player.isCreative()
                ? 0.0f : super.getDestroyProgress(state, player, level, pos);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        if (player.isSpectator() || !(level.getBlockEntity(pos) instanceof VaultCrateBlockEntity crate)) {
            return InteractionResult.CONSUME;
        }
        Vaults.relockIfDue(serverLevel, pos);
        state = level.getBlockState(pos);
        if (state.getValue(LOCKED)) {
            VaultTier tier = state.getValue(TIER);
            ItemStack card = player.getItemInHand(hand);
            if (!card.is(tier.keycard())) {
                card = player.getItemInHand(hand == InteractionHand.MAIN_HAND
                        ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
            }
            if (!card.is(tier.keycard())) {
                level.playSound(null, pos, SoundEvents.NOTE_BLOCK_BASS.get(), SoundSource.BLOCKS, 0.8f, 0.65f);
                player.displayClientMessage(Component.translatable("message.zombieworld.vault.requires",
                        tier.keycard().getDescription()), true);
                return InteractionResult.CONSUME;
            }
            if (!Vaults.unlock(serverLevel, pos, player)) {
                player.displayClientMessage(Component.translatable("message.zombieworld.vault.missing_loot"), true);
                return InteractionResult.CONSUME;
            }
            if (!player.isCreative()) {
                card.shrink(1);
                if (player instanceof ServerPlayer serverPlayer) {
                    Skills.openVault(serverPlayer);
                }
            }
        }
        player.openMenu(crate);
        return InteractionResult.CONSUME;
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level instanceof ServerLevel serverLevel && !state.is(oldState.getBlock())) {
            Vaults.trackPoolPlacement(serverLevel, pos, state.getValue(TIER));
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock())) {
            if (level instanceof ServerLevel serverLevel) {
                Vaults.remove(serverLevel, pos);
                if (!state.getValue(LOCKED) && level.getBlockEntity(pos) instanceof VaultCrateBlockEntity crate) {
                    Containers.dropContents(level, pos, crate);
                }
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }
    }
}
