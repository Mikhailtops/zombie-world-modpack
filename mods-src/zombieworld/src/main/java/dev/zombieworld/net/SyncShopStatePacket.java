package dev.zombieworld.net;

import dev.zombieworld.client.ClientShop;
import dev.zombieworld.factions.TrustTier;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public record SyncShopStatePacket(UUID session, int revision, String title, String subtitle, String theme,
                                  int accent, long balance, int reputation, TrustTier trust,
                                  List<Offer> buy, List<Offer> sell, String message, boolean success, boolean closed) {
    private static final int MAX_OFFERS = 128;

    public record Offer(String id, ItemStack icon, String label, int count, int basePrice, int price, int minTrust,
                        int minContracts, boolean contractsMet, boolean allowed) {}

    public static void encode(SyncShopStatePacket packet, FriendlyByteBuf buf) {
        buf.writeUUID(packet.session);
        buf.writeVarInt(packet.revision);
        buf.writeUtf(packet.title, 96);
        buf.writeUtf(packet.subtitle, 120);
        buf.writeUtf(packet.theme, 16);
        buf.writeInt(packet.accent);
        buf.writeVarLong(packet.balance);
        buf.writeInt(packet.reputation);
        buf.writeEnum(packet.trust);
        writeOffers(buf, packet.buy);
        writeOffers(buf, packet.sell);
        buf.writeUtf(packet.message, 128);
        buf.writeBoolean(packet.success);
        buf.writeBoolean(packet.closed);
    }

    private static void writeOffers(FriendlyByteBuf buf, List<Offer> offers) {
        buf.writeVarInt(offers.size());
        for (Offer offer : offers) {
            buf.writeUtf(offer.id, 48);
            buf.writeItemStack(offer.icon, false);
            buf.writeUtf(offer.label, 96);
            buf.writeVarInt(offer.count);
            buf.writeVarInt(offer.basePrice);
            buf.writeVarInt(offer.price);
            buf.writeByte(offer.minTrust);
            buf.writeVarInt(offer.minContracts);
            buf.writeBoolean(offer.contractsMet);
            buf.writeBoolean(offer.allowed);
        }
    }

    public static SyncShopStatePacket decode(FriendlyByteBuf buf) {
        return new SyncShopStatePacket(buf.readUUID(), buf.readVarInt(), buf.readUtf(96), buf.readUtf(120),
                buf.readUtf(16), buf.readInt(), buf.readVarLong(), buf.readInt(), buf.readEnum(TrustTier.class),
                readOffers(buf), readOffers(buf), buf.readUtf(128), buf.readBoolean(), buf.readBoolean());
    }

    private static List<Offer> readOffers(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_OFFERS) {
            throw new IllegalArgumentException("Invalid shop offer count");
        }
        List<Offer> offers = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            offers.add(new Offer(buf.readUtf(48), buf.readItem(), buf.readUtf(96), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readUnsignedByte(), buf.readVarInt(),
                    buf.readBoolean(), buf.readBoolean()));
        }
        return List.copyOf(offers);
    }

    public static void handle(SyncShopStatePacket packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientShop.update(packet));
        context.setPacketHandled(true);
    }
}
