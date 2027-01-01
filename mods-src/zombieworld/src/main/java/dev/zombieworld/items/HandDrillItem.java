package dev.zombieworld.items;

import dev.zombieworld.loot.ClaimProtection;
import dev.zombieworld.zones.ZoneManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import java.util.List;

public final class HandDrillItem extends PickaxeItem {
    private static final ResourceLocation DIESEL = ResourceLocation.fromNamespaceAndPath("car", "bio_diesel_bucket");
    private static final int TANK = 160;
    private static final String FUEL = "DrillFuel";

    public HandDrillItem(Properties properties) {
        super(Tiers.IRON, 1, -3.0F, properties);
    }

    private static final class Claims {
        static final ClaimProtection API = new ClaimProtection();
    }

    public static int fuel(ItemStack stack) {
        return stack.hasTag() ? Math.max(0, Math.min(TANK, stack.getTag().getInt(FUEL))) : 0;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var drill = player.getItemInHand(hand);
        if (player.isShiftKeyDown() && hand == InteractionHand.MAIN_HAND && fuel(drill) < TANK) {
            ItemStack fuel = player.getOffhandItem();
            boolean diesel = BuiltInRegistries.ITEM.getKey(fuel.getItem()).equals(DIESEL);
            int amount = diesel ? 160 : fuel.is(Items.COAL) || fuel.is(Items.CHARCOAL) ? 16 : 0;
            if (amount > 0) {
                if (!level.isClientSide) {
                    drill.getOrCreateTag().putInt(FUEL, Math.min(TANK, fuel(drill) + amount));
                    if (!player.getAbilities().instabuild) {
                        fuel.shrink(1);
                        if (diesel) {
                            if (fuel.isEmpty()) player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.BUCKET));
                            else player.getInventory().placeItemBackInInventory(new ItemStack(Items.BUCKET));
                        }
                    }
                    player.displayClientMessage(Component.translatable("item.zombieworld.hand_drill.fuel", fuel(drill), TANK), true);
                }
                return InteractionResultHolder.sidedSuccess(drill, level.isClientSide);
            }
        }
        if (!level.dimension().equals(Level.OVERWORLD) || player.isSpectator()) {
            if (!level.isClientSide) player.displayClientMessage(Component.translatable("item.zombieworld.hand_drill.wilderness"), true);
            return InteractionResultHolder.fail(drill);
        }
        if (fuel(drill) == 0 && !player.getAbilities().instabuild) {
            if (!level.isClientSide) player.displayClientMessage(Component.translatable("item.zombieworld.hand_drill.empty"), true);
            return InteractionResultHolder.fail(drill);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(drill);
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return 72000;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.BLOCK;
    }

    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return player.isUsingItem() && player.getUseItem().getItem() == this;
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int time) {
        if (!(level instanceof ServerLevel server) || !(entity instanceof ServerPlayer player)) return;
        if (!level.dimension().equals(Level.OVERWORLD) || player.isSpectator()
                || (fuel(stack) <= 0 && !player.getAbilities().instabuild)) {
            player.stopUsingItem();
            return;
        }
        if ((getUseDuration(stack) - time) % 8 != 7) return;
        var eyes = player.getEyePosition();
        var hit = level.clip(new ClipContext(eyes, eyes.add(player.getLookAngle().scale(4.5)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) return;
        BlockPos pos = hit.getBlockPos();
        if (!server.isLoaded(pos) || !server.getWorldBorder().isWithinBounds(pos)
                || ZoneManager.isSafe(server, pos) || !Claims.API.allowsOwner(server, pos, player.getUUID())) {
            player.displayClientMessage(Component.translatable("item.zombieworld.hand_drill.protected"), true);
            player.stopUsingItem();
            return;
        }
        BlockState state = server.getBlockState(pos);
        if (!state.is(BlockTags.MINEABLE_WITH_PICKAXE) || state.getDestroySpeed(level, pos) < 0 || state.hasBlockEntity()
                || !stack.isCorrectToolForDrops(state) || !player.mayInteract(server, pos)) return;
        int remainingFuel = fuel(stack);
        if (!player.gameMode.destroyBlock(pos)) return;
        if (!player.getAbilities().instabuild && !stack.isEmpty()) stack.getOrCreateTag().putInt(FUEL, remainingFuel - 1);
        float pitch = 0.75F + server.random.nextFloat() * 0.25F;
        server.playSound(null, pos, SoundEvents.PISTON_EXTEND, SoundSource.PLAYERS, 0.8F, pitch);
        server.sendParticles(ParticleTypes.SMOKE, pos.getX() + 0.5, pos.getY() + 0.65, pos.getZ() + 0.5, 4, 0.3, 0.2, 0.3, 0.02);
        if (server.getGameTime() % 40 < 8) {
            for (Zombie zombie : server.getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(18),
                    mob -> mob.getTarget() == null && mob.isAlive()
                            && mob.distanceToSqr(player) <= 18 * 18)) zombie.setTarget(player);
        }
    }

    @Override
    public void appendHoverText(ItemStack item, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.zombieworld.hand_drill.fuel", fuel(item), TANK));
        tooltip.add(Component.translatable("item.zombieworld.hand_drill.tooltip"));
        tooltip.add(Component.translatable("item.zombieworld.hand_drill.wilderness"));
    }
}
