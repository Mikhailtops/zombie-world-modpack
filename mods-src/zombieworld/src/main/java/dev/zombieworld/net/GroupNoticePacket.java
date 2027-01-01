package dev.zombieworld.net;

import dev.zombieworld.client.GroupScreen;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public record GroupNoticePacket(Component message) {
    public static void encode(GroupNoticePacket packet, FriendlyByteBuf buf) {
        buf.writeComponent(packet.message);
    }

    public static GroupNoticePacket decode(FriendlyByteBuf buf) {
        return new GroupNoticePacket(buf.readComponent());
    }

    public static void handle(GroupNoticePacket packet, Supplier<NetworkEvent.Context> context) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> GroupScreen.notice(packet.message));
        context.get().setPacketHandled(true);
    }
}
