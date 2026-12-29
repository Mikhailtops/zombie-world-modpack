package dev.zombieworld.client;

import dev.zombieworld.net.SyncCityZonesPacket;
import dev.zombieworld.zones.ZoneTier;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

public final class ClientCityZones {
    public record Resolved(String name, ZoneTier tier, boolean manual) {}

    private static final CopyOnWriteArrayList<SyncCityZonesPacket.Entry> ENTRIES = new CopyOnWriteArrayList<>();
    private static final AtomicInteger VERSION = new AtomicInteger(1);
    private static volatile int ringCenterX = 117;
    private static volatile int ringCenterZ = 237;
    private static volatile int t1Radius = 900;
    private static volatile int t2Radius = 2200;
    private static volatile boolean showRings = false;

    private ClientCityZones() {}

    public static void update(SyncCityZonesPacket pkt) {
        ringCenterX = pkt.ringCenterX();
        ringCenterZ = pkt.ringCenterZ();
        t1Radius = pkt.t1Radius();
        t2Radius = pkt.t2Radius();
        showRings = pkt.showRings();
        ENTRIES.clear();
        ENTRIES.addAll(pkt.entries());
        VERSION.incrementAndGet();
        ClientBootstrap.invalidateXaeroHashes();
    }

    public static void clear() {
        ENTRIES.clear();
        showRings = false;
        VERSION.incrementAndGet();
        ClientBootstrap.invalidateXaeroHashes();
    }

    public static int version() {
        return VERSION.get();
    }

    public static boolean showRings() {
        return showRings;
    }

    public static List<SyncCityZonesPacket.Entry> entries() {
        return ENTRIES;
    }

    public static Resolved resolveBlock(int blockX, int blockZ) {
        SyncCityZonesPacket.Entry best = ENTRIES.stream()
                .filter(e -> contains(e, blockX, blockZ))
                .min(Comparator.comparingLong(ClientCityZones::area))
                .orElse(null);
        if (best != null) {
            ZoneTier tier = ZoneTier.byId(best.tierId());
            return new Resolved(best.name(), tier == null ? ZoneTier.T1 : tier, true);
        }
        if (!showRings) {
            return null;
        }
        double dist = Math.hypot(blockX - ringCenterX, blockZ - ringCenterZ);
        if (dist <= t1Radius) {
            return new Resolved("Внешние кварталы", ZoneTier.T1, false);
        }
        if (dist <= t2Radius) {
            return new Resolved("Городской пояс", ZoneTier.T2, false);
        }
        return new Resolved("Красная зона", ZoneTier.T3, false);
    }

    private static boolean contains(SyncCityZonesPacket.Entry e, int x, int z) {
        if (e.circle()) {
            long dx = (long) x - e.centerX();
            long dz = (long) z - e.centerZ();
            return dx * dx + dz * dz <= (long) e.radius() * e.radius();
        }
        return x >= e.minX() && x <= e.maxX() && z >= e.minZ() && z <= e.maxZ();
    }

    private static long area(SyncCityZonesPacket.Entry e) {
        if (e.circle()) {
            return (long) Math.PI * e.radius() * e.radius();
        }
        return (long) (e.maxX() - e.minX() + 1) * (e.maxZ() - e.minZ() + 1);
    }
}
