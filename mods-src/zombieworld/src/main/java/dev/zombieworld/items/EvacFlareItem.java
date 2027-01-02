package dev.zombieworld.items;

import dev.zombieworld.evac.HeliEvacManager;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public final class EvacFlareItem extends Item {
    public enum Target {
        OVERWORLD,
        CITY
    }

    private final Target target;

    public EvacFlareItem(Target target, Properties properties) {
        super(properties);
        this.target = target;
    }

    public Target target() {
        return target;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            return InteractionResultHolder.success(stack);
        }
        if (!(player instanceof ServerPlayer caller) || !caller.isAlive() || caller.isSpectator()) {
            return InteractionResultHolder.fail(stack);
        }
        if (!HeliEvacManager.requestEvac(caller, target)) {
            return InteractionResultHolder.fail(stack);
        }
        if (!caller.isCreative()) {
            stack.shrink(1);
        }
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        String key = target == Target.OVERWORLD
                ? "item.zombieworld.evac_flare_overworld.desc"
                : "item.zombieworld.evac_flare_city.desc";
        tooltip.add(Component.translatable(key).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.zombieworld.evac_flare.pad").withStyle(ChatFormatting.DARK_GRAY));
    }
}
