package dev.zombieworld.net;

import dev.zombieworld.client.ClientZones;
import dev.zombieworld.events.EventClass;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public final class SyncEventZonesPacket {
    public static final int STATE_WARNING = 0;
    public static final int STATE_LOCKED = 1;
    public static final int STATE_UNLOCKED = 2;
    public static final int STATE_SIREN = 3;

    public record Zone(
            int id,
            String typeId,
            String label,
            EventClass eventClass,
            int chunkX,
            int chunkZ,
            int radiusChunks,
            int state,
            String statusText,
            float progress,
            int x,
            int y,
            int z
    ) {}

    private final List<Zone> zones;

    public SyncEventZonesPacket(List<Zone> zones) {
        this.zones = zones;
    }

    public List<Zone> zones() {
        return zones;
    }

    public static void encode(SyncEventZonesPacket pkt, FriendlyByteBuf buf) {
        int count = Math.min(64, pkt.zones.size());
        buf.writeVarInt(count);
        for (Zone z : pkt.zones.subList(0, count)) {
            buf.writeVarInt(z.id());
            buf.writeUtf(z.typeId(), 32);
            buf.writeUtf(z.label(), 64);
            buf.writeBoolean(z.eventClass() != null);
            if (z.eventClass() != null) {
                buf.writeEnum(z.eventClass());
            }
            buf.writeInt(z.chunkX());
            buf.writeInt(z.chunkZ());
            buf.writeVarInt(z.radiusChunks());
            buf.writeByte(z.state());
            buf.writeUtf(z.statusText(), 40);
            buf.writeFloat(z.progress());
            buf.writeInt(z.x());
            buf.writeInt(z.y());
            buf.writeInt(z.z());
        }
    }

    public static SyncEventZonesPacket decode(FriendlyByteBuf buf) {
        int count = Math.min(64, buf.readVarInt());
        List<Zone> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(new Zone(
                    buf.readVarInt(),
                    buf.readUtf(32),
                    buf.readUtf(64),
                    buf.readBoolean() ? buf.readEnum(EventClass.class) : null,
                    buf.readInt(),
                    buf.readInt(),
                    buf.readVarInt(),
                    buf.readUnsignedByte(),
                    buf.readUtf(40),
                    buf.readFloat(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt()
            ));
        }
        return new SyncEventZonesPacket(list);
    }

    public static void handle(SyncEventZonesPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        ctxSupplier.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientZones.update(pkt.zones)));
        ctxSupplier.get().setPacketHandled(true);
    }
}
