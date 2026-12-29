package dev.zombieworld.client;

import dev.zombieworld.net.SyncPdaStatePacket;
import net.minecraft.client.Minecraft;

public final class ClientPda {
    private static volatile SyncPdaStatePacket lastState;

    private ClientPda() {}

    public static void receive(SyncPdaStatePacket pkt) {
        lastState = pkt;
        Minecraft mc = Minecraft.getInstance();
        if (pkt.openScreen) {
            mc.setScreen(new PdaScreen(pkt));
        } else if (mc.screen instanceof PdaScreen screen) {
            screen.updateState(pkt);
        }
    }

    public static SyncPdaStatePacket lastState() {
        return lastState;
    }

    public static void clear() {
        lastState = null;
    }
}
