package dev.zombieworld.net;

import dev.zombieworld.pda.PdaManager;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

public final class PdaOrderPacket {
    private final int offerIndex;
    private final int quantity;

    public PdaOrderPacket(int offerIndex, int quantity) {
        this.offerIndex = offerIndex;
        this.quantity = quantity;
    }

    public static void encode(PdaOrderPacket pkt, FriendlyByteBuf buf) {
        buf.writeVarInt(pkt.offerIndex);
        buf.writeVarInt(pkt.quantity);
    }

    public static PdaOrderPacket decode(FriendlyByteBuf buf) {
        return new PdaOrderPacket(buf.readVarInt(), buf.readVarInt());
    }

    public static void handle(PdaOrderPacket pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer sender = ctx.get().getSender();
            if (sender != null && PdaManager.instance() != null) {
                PdaManager.instance().handleOrder(sender, pkt.offerIndex, pkt.quantity);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
