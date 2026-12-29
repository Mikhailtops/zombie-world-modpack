package dev.zombieworld.net;

import dev.zombieworld.pda.PdaManager;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

public final class PdaOrderPacket {
    private final int offerIndex;

    public PdaOrderPacket(int offerIndex) {
        this.offerIndex = offerIndex;
    }

    public static void encode(PdaOrderPacket pkt, FriendlyByteBuf buf) {
        buf.writeVarInt(pkt.offerIndex);
    }

    public static PdaOrderPacket decode(FriendlyByteBuf buf) {
        return new PdaOrderPacket(buf.readVarInt());
    }

    public static void handle(PdaOrderPacket pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer sender = ctx.get().getSender();
            if (sender != null && PdaManager.instance() != null) {
                PdaManager.instance().handleOrder(sender, pkt.offerIndex);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
