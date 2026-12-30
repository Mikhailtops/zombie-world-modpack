package dev.zombieworld.net;

import dev.zombieworld.client.ClientPda;
import dev.zombieworld.events.EventClass;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public final class SyncPdaStatePacket {
    public enum Signal { NONE, BASE, TOWER }
    public record EventInfo(int id, String typeId, String label, EventClass eventClass, int state,
                            String status, int secondsLeft, int x, int y, int z) {}
    public record FactionInfo(String id, String name, int score, String tier) {}
    public record OfferInfo(String id, String title, String category, int price, String trend, boolean allowed) {}

    public final boolean openScreen;
    public final boolean online;
    public final Signal signal;
    public final String zoneName;
    public final String zoneTierId;
    public final long balance;
    public final int discountPct;
    public final List<EventInfo> events;
    public final List<FactionInfo> factions;
    public final List<OfferInfo> offers;
    public final List<String> radioLog;

    public SyncPdaStatePacket(boolean openScreen, Signal signal, String zoneName, String zoneTierId,
                              long balance, int discountPct,
                              List<EventInfo> events, List<FactionInfo> factions,
                              List<OfferInfo> offers, List<String> radioLog) {
        this.openScreen = openScreen;
        this.signal = signal;
        this.online = signal != Signal.NONE;
        this.zoneName = zoneName;
        this.zoneTierId = zoneTierId;
        this.balance = balance;
        this.discountPct = discountPct;
        this.events = events;
        this.factions = factions;
        this.offers = offers;
        this.radioLog = radioLog;
    }

    public static void encode(SyncPdaStatePacket p, FriendlyByteBuf buf) {
        buf.writeBoolean(p.openScreen);
        buf.writeEnum(p.signal);
        buf.writeUtf(p.zoneName, 64);
        buf.writeUtf(p.zoneTierId, 16);
        buf.writeVarLong(p.balance);
        buf.writeVarInt(p.discountPct);

        int eventCount = Math.min(32, p.events.size());
        buf.writeVarInt(eventCount);
        for (EventInfo e : p.events.subList(0, eventCount)) {
            buf.writeVarInt(e.id());
            buf.writeUtf(e.typeId(), 24);
            buf.writeUtf(e.label(), 64);
            buf.writeEnum(e.eventClass());
            buf.writeByte(e.state());
            buf.writeUtf(e.status(), 32);
            buf.writeVarInt(e.secondsLeft());
            buf.writeInt(e.x());
            buf.writeInt(e.y());
            buf.writeInt(e.z());
        }

        buf.writeVarInt(p.factions.size());
        for (FactionInfo f : p.factions) {
            buf.writeUtf(f.id(), 24);
            buf.writeUtf(f.name(), 48);
            buf.writeVarInt(f.score());
            buf.writeUtf(f.tier(), 32);
        }

        buf.writeVarInt(p.offers.size());
        for (OfferInfo o : p.offers) {
            buf.writeUtf(o.id(), 48);
            buf.writeUtf(o.title(), 64);
            buf.writeUtf(o.category(), 32);
            buf.writeVarInt(o.price());
            buf.writeUtf(o.trend(), 16);
            buf.writeBoolean(o.allowed());
        }

        buf.writeVarInt(p.radioLog.size());
        for (String line : p.radioLog) {
            buf.writeUtf(line, 128);
        }
    }

    public static SyncPdaStatePacket decode(FriendlyByteBuf buf) {
        boolean open = buf.readBoolean();
        Signal signal = buf.readEnum(Signal.class);
        String zName = buf.readUtf(64);
        String zTier = buf.readUtf(16);
        long bal = buf.readVarLong();
        int disc = buf.readVarInt();

        int ec = Math.min(32, buf.readVarInt());
        List<EventInfo> events = new ArrayList<>(ec);
        for (int i = 0; i < ec; i++) {
            events.add(new EventInfo(buf.readVarInt(), buf.readUtf(24), buf.readUtf(64),
                    buf.readEnum(EventClass.class), buf.readUnsignedByte(),
                    buf.readUtf(32), buf.readVarInt(), buf.readInt(), buf.readInt(), buf.readInt()));
        }

        int fc = Math.min(16, buf.readVarInt());
        List<FactionInfo> factions = new ArrayList<>(fc);
        for (int i = 0; i < fc; i++) {
            factions.add(new FactionInfo(buf.readUtf(24), buf.readUtf(48), buf.readVarInt(), buf.readUtf(32)));
        }

        int oc = Math.min(32, buf.readVarInt());
        List<OfferInfo> offers = new ArrayList<>(oc);
        for (int i = 0; i < oc; i++) {
            offers.add(new OfferInfo(buf.readUtf(48), buf.readUtf(64), buf.readUtf(32),
                    buf.readVarInt(), buf.readUtf(16), buf.readBoolean()));
        }

        int lc = Math.min(20, buf.readVarInt());
        List<String> logs = new ArrayList<>(lc);
        for (int i = 0; i < lc; i++) {
            logs.add(buf.readUtf(128));
        }

        return new SyncPdaStatePacket(open, signal, zName, zTier, bal, disc, events, factions, offers, logs);
    }

    public static void handle(SyncPdaStatePacket pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPda.receive(pkt)));
        ctx.get().setPacketHandled(true);
    }
}
