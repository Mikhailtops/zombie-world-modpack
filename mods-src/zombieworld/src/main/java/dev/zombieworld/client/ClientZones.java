package dev.zombieworld.client;

import dev.zombieworld.net.SyncEventZonesPacket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

public final class ClientZones {
    private static final CopyOnWriteArrayList<SyncEventZonesPacket.Zone> ZONES = new CopyOnWriteArrayList<>();
    private static final AtomicInteger VERSION = new AtomicInteger(1);

    private ClientZones() {}

    public static void update(List<SyncEventZonesPacket.Zone> zones) {
        ZONES.clear();
        ZONES.addAll(zones);
        VERSION.incrementAndGet();
        ClientBootstrap.invalidateXaeroHashes();
        ClientEventWaypoints.sync(zones);
    }

    public static void clear() {
        if (!ZONES.isEmpty()) {
            ZONES.clear();
            VERSION.incrementAndGet();
            ClientBootstrap.invalidateXaeroHashes();
        }
        ClientEventWaypoints.clear();
    }

    public static List<SyncEventZonesPacket.Zone> all() {
        return ZONES;
    }

    public static int version() {
        return VERSION.get();
    }

    public static SyncEventZonesPacket.Zone findAtChunk(int chunkX, int chunkZ) {
        for (SyncEventZonesPacket.Zone z : ZONES) {
            if (Math.abs(chunkX - z.chunkX()) <= z.radiusChunks()
                    && Math.abs(chunkZ - z.chunkZ()) <= z.radiusChunks()) {
                return z;
            }
        }
        return null;
    }
}
