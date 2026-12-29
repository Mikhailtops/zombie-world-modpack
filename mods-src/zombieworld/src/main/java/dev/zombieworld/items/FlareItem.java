package dev.zombieworld.items;

import dev.zombieworld.events.EventManager;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public class FlareItem extends Item {
    public enum Kind { GREEN, RED }

    private final Kind kind;

    public FlareItem(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            return InteractionResultHolder.success(stack);
        }
        EventManager manager = EventManager.instance();
        if (manager == null || !(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResultHolder.pass(stack);
        }
        boolean activated = kind == Kind.GREEN
                ? manager.useGreenFlare(serverLevel, serverPlayer)
                : manager.useRedFlare(serverLevel, serverPlayer);
        if (!activated) {
            return InteractionResultHolder.fail(stack);
        }
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        player.getCooldowns().addCooldown(this, 40);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        if (kind == Kind.GREEN) {
            tooltip.add(Component.literal("Вызывает аирдроп в zombieworld:city").withStyle(ChatFormatting.GREEN));
            tooltip.add(Component.literal("Дым горит 10 секунд").withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.literal("Приманивает зомби в радиусе 32 блоков").withStyle(ChatFormatting.RED));
            tooltip.add(Component.literal("Дым горит 20 секунд").withStyle(ChatFormatting.GRAY));
        }
    }
}
