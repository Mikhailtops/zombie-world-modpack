package dev.zombieworld.net;

import dev.zombieworld.pda.PdaManager;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

public final class PdaRefreshPacket {
    public PdaRefreshPacket() {}

    public static void encode(PdaRefreshPacket pkt, FriendlyByteBuf buf) {}

    public static PdaRefreshPacket decode(FriendlyByteBuf buf) {
        return new PdaRefreshPacket();
    }

    public static void handle(PdaRefreshPacket pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer sender = ctx.get().getSender();
            if (sender != null && PdaManager.instance() != null) {
                PdaManager.instance().sendState(sender, false);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
