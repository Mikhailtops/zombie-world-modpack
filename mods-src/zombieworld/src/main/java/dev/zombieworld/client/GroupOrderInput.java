package dev.zombieworld.client;

import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.net.GroupActionPacket;
import dev.zombieworld.net.ModNetwork;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.event.InputEvent;

final class GroupOrderInput {
    private static Order pending;
    private static UUID recruit;
    private static int ticks;

    static void arm(UUID id, Order order) {
        pending = order;
        recruit = id;
        ticks = 200;
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.translatable("group.zombieworld.aim_order"), true);
    }

    static void click(InputEvent.InteractionKeyMappingTriggered event) {
        if (pending == null || Minecraft.getInstance().screen != null || (!event.isUseItem() && !event.isAttack())) return;
        event.setSwingHand(false);
        event.setCanceled(true);
        if (event.isUseItem()) ModNetwork.sendGroupAction(new GroupActionPacket(GroupActionPacket.Action.ORDER, "",
                Palette.OLIVE, 0, 0, Role.MEMBER, Armor.LEATHER, Weapon.AXE, recruit, pending, Operation.CACHE));
        clear();
    }

    static void tick() {
        if (pending != null && (--ticks <= 0 || Minecraft.getInstance().screen != null)) clear();
    }

    static void clear() {
        pending = null;
        recruit = null;
        ticks = 0;
    }

    private GroupOrderInput() {}
}
