package dev.zombieworld.net;

import dev.zombieworld.admin.AdminGuard;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

public record AdminActionPacket(Action action, UUID target, String text) {
    public enum Action {
        OPEN, REFRESH, INSPECT_INV,
        TP_TO, TP_HERE, TOGGLE_SPEC, HEAL, KICK,
        TOGGLE_FREEZE, CONFISCATE_ILLEGAL,
        CLEAR_ALERTS, TOGGLE_MUTE,
        TIME_DAY, TIME_NIGHT, WEATHER_CLEAR,
        AIRDROP_C1, AIRDROP_C2, AIRDROP_C3, HORDE, STOP_EVENTS,
        RELOAD_CONFIGS, SAVE_WORLD, CLEAR_MOBS, AUDIT_SNAPSHOT,
        RAID_C1, RAID_C2, RAID_C3, ZOMBIE_WAVE
    }

    public static AdminActionPacket simple(Action action) {
        return new AdminActionPacket(action, null, "");
    }

    public static void encode(AdminActionPacket p, FriendlyByteBuf buf) {
        buf.writeEnum(p.action);
        buf.writeBoolean(p.target != null);
        if (p.target != null) buf.writeUUID(p.target);
        buf.writeUtf(p.text == null ? "" : p.text, 64);
    }

    public static AdminActionPacket decode(FriendlyByteBuf buf) {
        Action action = buf.readEnum(Action.class);
        UUID target = buf.readBoolean() ? buf.readUUID() : null;
        String text = buf.readUtf(64);
        return new AdminActionPacket(action, target, text);
    }

    public static void handle(AdminActionPacket pkt, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer sender = ctx.get().getSender();
        if (sender != null) {
            AdminGuard.handleAction(sender, pkt);
        }
        ctx.get().setPacketHandled(true);
    }
}
