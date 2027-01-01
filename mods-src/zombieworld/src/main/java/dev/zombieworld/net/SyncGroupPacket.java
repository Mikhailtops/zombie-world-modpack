package dev.zombieworld.net;

import dev.zombieworld.client.GroupScreen;
import dev.zombieworld.groups.GroupCatalog;
import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupData;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public record SyncGroupPacket(boolean open, long balance, String invitation, String name, Palette palette, int emblem,
                              boolean owner, int xp, boolean hasTerminal, boolean nearTerminal, String coordinates,
                              List<String> members, List<Integer> candidates, List<Unit> recruits, int dispatchIn,
                              Operation report, String reportCoordinates) {
    public record Unit(UUID id, Role role, int skin, Armor armor, Weapon weapon, Order order, String callsign,
                       int health, int ammo, Operation operation, int returnsIn) {
        private void write(FriendlyByteBuf buf) {
            buf.writeUUID(id);
            buf.writeEnum(role);
            buf.writeVarInt(skin);
            buf.writeEnum(armor);
            buf.writeEnum(weapon);
            buf.writeEnum(order);
            buf.writeUtf(callsign, 24);
            buf.writeVarInt(health);
            buf.writeVarInt(ammo);
            buf.writeNullable(operation, (out, value) -> out.writeEnum(value));
            buf.writeVarInt(returnsIn);
        }

        private static Unit read(FriendlyByteBuf buf) {
            return new Unit(buf.readUUID(), buf.readEnum(Role.class), buf.readVarInt(), buf.readEnum(Armor.class),
                    buf.readEnum(Weapon.class), buf.readEnum(Order.class), buf.readUtf(24), buf.readVarInt(),
                    buf.readVarInt(), buf.readNullable(in -> in.readEnum(Operation.class)), buf.readVarInt());
        }
    }

    public SyncGroupPacket {
        members = List.copyOf(members);
        candidates = List.copyOf(candidates);
        recruits = List.copyOf(recruits);
    }

    public static SyncGroupPacket empty(boolean open, long balance, String invitation) {
        return new SyncGroupPacket(open, balance, invitation, "", Palette.OLIVE, 0, false, 0, false,
                false, "", List.of(), List.of(), List.of(), 0, null, "");
    }

    public static void encode(SyncGroupPacket packet, FriendlyByteBuf buf) {
        buf.writeBoolean(packet.open);
        buf.writeVarLong(packet.balance);
        buf.writeUtf(packet.invitation, 24);
        buf.writeUtf(packet.name, 24);
        buf.writeEnum(packet.palette);
        buf.writeVarInt(packet.emblem);
        buf.writeBoolean(packet.owner);
        buf.writeVarInt(packet.xp);
        buf.writeBoolean(packet.hasTerminal);
        buf.writeBoolean(packet.nearTerminal);
        buf.writeUtf(packet.coordinates, 48);
        buf.writeCollection(packet.members, (out, entry) -> out.writeUtf(entry, 24));
        buf.writeCollection(packet.candidates, (out, skin) -> out.writeVarInt(skin));
        buf.writeCollection(packet.recruits, (out, unit) -> unit.write(out));
        buf.writeVarInt(packet.dispatchIn);
        buf.writeNullable(packet.report, (out, report) -> out.writeEnum(report));
        buf.writeUtf(packet.reportCoordinates, 48);
    }

    public static SyncGroupPacket decode(FriendlyByteBuf buf) {
        return new SyncGroupPacket(buf.readBoolean(), buf.readVarLong(), buf.readUtf(24), buf.readUtf(24),
                buf.readEnum(Palette.class), buf.readVarInt(), buf.readBoolean(), buf.readVarInt(),
                buf.readBoolean(), buf.readBoolean(), buf.readUtf(48),
                buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, GroupData.MAX_MEMBERS), in -> in.readUtf(24)),
                buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, GroupCatalog.SKIN_COUNT), FriendlyByteBuf::readVarInt),
                buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, GroupData.MAX_RECRUITS), Unit::read),
                buf.readVarInt(), buf.readNullable(in -> in.readEnum(Operation.class)), buf.readUtf(48));
    }

    public static void handle(SyncGroupPacket packet, Supplier<NetworkEvent.Context> context) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> GroupScreen.receive(packet));
        context.get().setPacketHandled(true);
    }
}
