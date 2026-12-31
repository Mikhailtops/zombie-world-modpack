package dev.zombieworld.net;

import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.Skills;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

public record SkillActionPacket(Action action, SkillBranch branch, boolean open) {
    public enum Action { SELECT, RESET, MARK_TARGET, REFRESH }

    public static void encode(SkillActionPacket packet, FriendlyByteBuf buf) {
        buf.writeEnum(packet.action);
        buf.writeEnum(packet.branch);
        buf.writeBoolean(packet.open);
    }

    public static SkillActionPacket decode(FriendlyByteBuf buf) {
        return new SkillActionPacket(buf.readEnum(Action.class), buf.readEnum(SkillBranch.class), buf.readBoolean());
    }

    public static void handle(SkillActionPacket packet, Supplier<NetworkEvent.Context> context) {
        var ctx = context.get();
        if (ctx.getSender() != null) {
            Skills.handle(ctx.getSender(), packet);
        }
        ctx.setPacketHandled(true);
    }
}
