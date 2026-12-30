package dev.zombieworld.net;

import dev.zombieworld.client.ClientShop;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public record OpenShopPacket(SyncShopStatePacket state) {
    public static void encode(OpenShopPacket packet, FriendlyByteBuf buf) {
        SyncShopStatePacket.encode(packet.state, buf);
    }

    public static OpenShopPacket decode(FriendlyByteBuf buf) {
        return new OpenShopPacket(SyncShopStatePacket.decode(buf));
    }

    public static void handle(OpenShopPacket packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientShop.open(packet.state));
        context.setPacketHandled(true);
    }
}
