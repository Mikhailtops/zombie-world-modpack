package dev.zombieworld.net;

import dev.zombieworld.pda.PdaManager;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

public final class PdaOrderPacket {
    private final String offerId;
    private final int quantity;
    private final int shownPrice;

    public PdaOrderPacket(String offerId, int quantity, int shownPrice) {
        this.offerId = offerId;
        this.quantity = quantity;
        this.shownPrice = shownPrice;
    }

    public static void encode(PdaOrderPacket pkt, FriendlyByteBuf buf) {
        buf.writeUtf(pkt.offerId, 48);
        buf.writeVarInt(pkt.quantity);
        buf.writeVarInt(pkt.shownPrice);
    }

    public static PdaOrderPacket decode(FriendlyByteBuf buf) {
        return new PdaOrderPacket(buf.readUtf(48), buf.readVarInt(), buf.readVarInt());
    }

    public static void handle(PdaOrderPacket pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer sender = ctx.get().getSender();
            if (sender != null && PdaManager.instance() != null) {
                PdaManager.instance().handleOrder(sender, pkt.offerId, pkt.quantity, pkt.shownPrice);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
