package dev.zombieworld.client;

import dev.zombieworld.net.SyncShopStatePacket;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class ClientShop {
    private ClientShop() {}

    public static void open(SyncShopStatePacket state) {
        Minecraft.getInstance().setScreen(new ShopScreen(state));
    }

    public static void update(SyncShopStatePacket state) {
        Minecraft client = Minecraft.getInstance();
        if (client.screen instanceof ShopScreen screen && screen.hasSession(state.session())) {
            if (state.closed()) {
                client.setScreen(null);
                if (client.player != null) {
                    client.player.displayClientMessage(Component.literal(state.message()), true);
                }
            } else {
                screen.update(state);
            }
        }
    }
}
