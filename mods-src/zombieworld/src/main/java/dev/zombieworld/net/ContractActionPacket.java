package dev.zombieworld.net;

import dev.zombieworld.quests.ContractManager;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

public record ContractActionPacket(Action action, String faction, String id) {
    public enum Action { OPEN, REFRESH, ACCEPT, CLAIM, CANCEL }

    public static void encode(ContractActionPacket packet, FriendlyByteBuf buffer) {
        buffer.writeEnum(packet.action);
        buffer.writeUtf(packet.faction, 24);
        buffer.writeUtf(packet.id, 48);
    }

    public static ContractActionPacket decode(FriendlyByteBuf buffer) {
        return new ContractActionPacket(buffer.readEnum(Action.class), buffer.readUtf(24), buffer.readUtf(48));
    }

    public static void handle(ContractActionPacket packet, Supplier<NetworkEvent.Context> context) {
        var ctx = context.get();
        if (ctx.getSender() != null) {
            ContractManager.handleAction(ctx.getSender(), packet);
        }
        ctx.setPacketHandled(true);
    }
}
