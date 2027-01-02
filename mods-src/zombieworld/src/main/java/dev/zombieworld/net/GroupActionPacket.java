package dev.zombieworld.net;

import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.Groups;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

public record GroupActionPacket(Action action, String text, Palette palette, int emblem, int skin,
                                Role role, Armor armor, Weapon weapon, UUID recruit, Order order, Operation operation, Post post, Profile profile, int amount) {
    public enum Action { OPEN, REFRESH, CREATE, ACCEPT, INVITE, LEAVE, HIRE, ORDER, RESUPPLY, DISPATCH, CLAIM, LOCATE, REFIT, DISMISS,
        UNIFORM, PROFILE, SET_POST, DEPOSIT, REDEEM, SUPPLY_DROP, RECALL, RESCUE, PROPOSE_ALLY, DECLARE_WAR, PROPOSE_PEACE, REPAIR }

    public GroupActionPacket(Action action, String text, Palette palette, int emblem, int skin,
                             Role role, Armor armor, Weapon weapon, UUID recruit, Order order, Operation operation) {
        this(action, text, palette, emblem, skin, role, armor, weapon, recruit, order, operation, Post.GATE, Profile.NONE, 0);
    }

    public static GroupActionPacket simple(Action action) {
        return new GroupActionPacket(action, "", Palette.OLIVE, 0, 0, Role.MEMBER,
                Armor.LEATHER, Weapon.AXE, null, Order.HOME, Operation.CACHE);
    }

    public static void encode(GroupActionPacket packet, FriendlyByteBuf buf) {
        buf.writeEnum(packet.action);
        buf.writeUtf(packet.text, 32);
        buf.writeEnum(packet.palette);
        buf.writeVarInt(packet.emblem);
        buf.writeVarInt(packet.skin);
        buf.writeEnum(packet.role);
        buf.writeEnum(packet.armor);
        buf.writeEnum(packet.weapon);
        buf.writeNullable(packet.recruit, (out, id) -> out.writeUUID(id));
        buf.writeEnum(packet.order);
        buf.writeEnum(packet.operation);
        buf.writeEnum(packet.post);
        buf.writeEnum(packet.profile);
        buf.writeVarInt(packet.amount);
    }

    public static GroupActionPacket decode(FriendlyByteBuf buf) {
        return new GroupActionPacket(buf.readEnum(Action.class), buf.readUtf(32), buf.readEnum(Palette.class),
                buf.readVarInt(), buf.readVarInt(), buf.readEnum(Role.class), buf.readEnum(Armor.class),
                buf.readEnum(Weapon.class), buf.readNullable(FriendlyByteBuf::readUUID), buf.readEnum(Order.class),
                buf.readEnum(Operation.class), buf.readEnum(Post.class),
                buf.readEnum(Profile.class), buf.readVarInt());
    }

    public static void handle(GroupActionPacket packet, Supplier<NetworkEvent.Context> context) {
        var ctx = context.get();
        if (ctx.getSender() != null) Groups.action(ctx.getSender(), packet);
        ctx.setPacketHandled(true);
    }
}
