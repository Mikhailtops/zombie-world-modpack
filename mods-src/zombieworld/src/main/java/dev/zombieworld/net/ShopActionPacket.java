package dev.zombieworld.net;

import dev.zombieworld.shop.ShopManager;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

public record ShopActionPacket(UUID session, int revision, Action action, String offerId, int quantity) {
    public enum Action { BUY, SELL, CLOSE }

    public static void encode(ShopActionPacket packet, FriendlyByteBuf buf) {
        buf.writeUUID(packet.session);
        buf.writeVarInt(packet.revision);
        buf.writeEnum(packet.action);
        buf.writeUtf(packet.offerId, 48);
        buf.writeVarInt(packet.quantity);
    }

    public static ShopActionPacket decode(FriendlyByteBuf buf) {
        return new ShopActionPacket(buf.readUUID(), buf.readVarInt(), buf.readEnum(Action.class),
                buf.readUtf(48), buf.readVarInt());
    }

    public static void handle(ShopActionPacket packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        if (context.getSender() != null && ShopManager.instance() != null) {
            ShopManager.instance().act(context.getSender(), packet);
        }
        context.setPacketHandled(true);
    }
}
