package dev.zombieworld.net;

import dev.zombieworld.client.ClientCityZones;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public final class SyncCityZonesPacket {
    public record Entry(
            String id,
            String name,
            String tierId,
            boolean circle,
            int minX,
            int maxX,
            int minZ,
            int maxZ,
            int centerX,
            int centerZ,
            int radius
    ) {}

    private final int ringCenterX;
    private final int ringCenterZ;
    private final int t1Radius;
    private final int t2Radius;
    private final boolean showRings;
    private final List<Entry> entries;

    public SyncCityZonesPacket(int ringCenterX, int ringCenterZ, int t1Radius, int t2Radius,
                               boolean showRings, List<Entry> entries) {
        this.ringCenterX = ringCenterX;
        this.ringCenterZ = ringCenterZ;
        this.t1Radius = t1Radius;
        this.t2Radius = t2Radius;
        this.showRings = showRings;
        this.entries = entries;
    }

    public int ringCenterX() { return ringCenterX; }
    public int ringCenterZ() { return ringCenterZ; }
    public int t1Radius() { return t1Radius; }
    public int t2Radius() { return t2Radius; }
    public boolean showRings() { return showRings; }
    public List<Entry> entries() { return entries; }

    public static void encode(SyncCityZonesPacket pkt, FriendlyByteBuf buf) {
        buf.writeInt(pkt.ringCenterX);
        buf.writeInt(pkt.ringCenterZ);
        buf.writeVarInt(pkt.t1Radius);
        buf.writeVarInt(pkt.t2Radius);
        buf.writeBoolean(pkt.showRings);
        buf.writeVarInt(pkt.entries.size());
        for (Entry e : pkt.entries) {
            buf.writeUtf(e.id(), 48);
            buf.writeUtf(e.name(), 96);
            buf.writeUtf(e.tierId(), 16);
            buf.writeBoolean(e.circle());
            buf.writeInt(e.minX());
            buf.writeInt(e.maxX());
            buf.writeInt(e.minZ());
            buf.writeInt(e.maxZ());
            buf.writeInt(e.centerX());
            buf.writeInt(e.centerZ());
            buf.writeVarInt(e.radius());
        }
    }

    public static SyncCityZonesPacket decode(FriendlyByteBuf buf) {
        int rcx = buf.readInt();
        int rcz = buf.readInt();
        int r1 = buf.readVarInt();
        int r2 = buf.readVarInt();
        boolean show = buf.readBoolean();
        int count = Math.min(256, buf.readVarInt());
        List<Entry> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(new Entry(
                    buf.readUtf(48),
                    buf.readUtf(96),
                    buf.readUtf(16),
                    buf.readBoolean(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readVarInt()
            ));
        }
        return new SyncCityZonesPacket(rcx, rcz, r1, r2, show, list);
    }

    public static void handle(SyncCityZonesPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        ctxSupplier.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientCityZones.update(pkt)));
        ctxSupplier.get().setPacketHandled(true);
    }
}
