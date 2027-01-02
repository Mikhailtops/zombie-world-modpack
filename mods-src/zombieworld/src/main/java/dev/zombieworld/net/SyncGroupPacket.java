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
                              Operation report, String reportCoordinates, Headquarters hq, List<Standing> standings) {
    public record Unit(UUID id, Role role, int skin, Armor armor, Weapon weapon, Order order, String callsign,
                       int health, int ammo, Operation operation, int returnsIn, boolean missing, boolean escort,
                       boolean wounded, String lastPosition) {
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
            buf.writeBoolean(missing);
            buf.writeBoolean(escort);
            buf.writeBoolean(wounded);
            buf.writeUtf(lastPosition, 48);
        }

        private static Unit read(FriendlyByteBuf buf) {
            return new Unit(buf.readUUID(), buf.readEnum(Role.class), buf.readVarInt(), buf.readEnum(Armor.class),
                    buf.readEnum(Weapon.class), buf.readEnum(Order.class), buf.readUtf(24), buf.readVarInt(),
                    buf.readVarInt(), buf.readNullable(in -> in.readEnum(Operation.class)), buf.readVarInt(),
                    buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readUtf(48));
        }
    }

    public record Headquarters(long treasury, Armor armor, Weapon weapon, Profile profile, int posts,
                               String lastDogs, int alarmIn, int raidIn) {
        static final Headquarters EMPTY = new Headquarters(0, Armor.LEATHER, Weapon.AXE, Profile.NONE, 0, "", 0, 0);

        private void write(FriendlyByteBuf buf) {
            buf.writeVarLong(treasury);
            buf.writeEnum(armor);
            buf.writeEnum(weapon);
            buf.writeEnum(profile);
            buf.writeVarInt(posts);
            buf.writeUtf(lastDogs,48);
            buf.writeVarInt(alarmIn);
            buf.writeVarInt(raidIn);
        }

        private static Headquarters read(FriendlyByteBuf buf) {
            return new Headquarters(buf.readVarLong(), buf.readEnum(Armor.class), buf.readEnum(Weapon.class),
                    buf.readEnum(Profile.class), buf.readVarInt(), buf.readUtf(48), buf.readVarInt(), buf.readVarInt());
        }
    }

    public record Standing(String name, Relation relation, int startsIn, int truceIn, GroupActionPacket.Action offer) {
        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(name, 24);
            buf.writeEnum(relation);
            buf.writeVarInt(startsIn);
            buf.writeVarInt(truceIn);
            buf.writeNullable(offer, (out, request) -> out.writeEnum(request));
        }

        private static Standing read(FriendlyByteBuf buf) {
            return new Standing(buf.readUtf(24), buf.readEnum(Relation.class), buf.readVarInt(), buf.readVarInt(),
                    buf.readNullable(in -> in.readEnum(GroupActionPacket.Action.class)));
        }
    }

    public SyncGroupPacket {
        members = List.copyOf(members);
        candidates = List.copyOf(candidates);
        recruits = List.copyOf(recruits);
        standings = List.copyOf(standings);
    }

    public static SyncGroupPacket empty(boolean open, long balance, String invitation) {
        return new SyncGroupPacket(open, balance, invitation, "", Palette.OLIVE, 0, false, 0, false,
                false, "", List.of(), List.of(), List.of(), 0, null, "", Headquarters.EMPTY, List.of());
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
        packet.hq.write(buf);
        buf.writeCollection(packet.standings, (out, standing) -> standing.write(out));
    }

    public static SyncGroupPacket decode(FriendlyByteBuf buf) {
        return new SyncGroupPacket(buf.readBoolean(), buf.readVarLong(), buf.readUtf(24), buf.readUtf(24),
                buf.readEnum(Palette.class), buf.readVarInt(), buf.readBoolean(), buf.readVarInt(),
                buf.readBoolean(), buf.readBoolean(), buf.readUtf(48),
                buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, GroupData.MAX_MEMBERS), in -> in.readUtf(24)),
                buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, GroupCatalog.SKIN_COUNT), FriendlyByteBuf::readVarInt),
                buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, GroupData.MAX_RECRUITS), Unit::read),
                buf.readVarInt(), buf.readNullable(in -> in.readEnum(Operation.class)), buf.readUtf(48), Headquarters.read(buf),
                buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, 128), Standing::read));
    }

    public static void handle(SyncGroupPacket packet, Supplier<NetworkEvent.Context> context) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> GroupScreen.receive(packet));
        context.get().setPacketHandled(true);
    }
}
