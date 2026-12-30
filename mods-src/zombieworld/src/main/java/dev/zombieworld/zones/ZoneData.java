package dev.zombieworld.zones;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

public final class ZoneData extends SavedData {
    public static final String DATA_NAME = "zombieworld_zones";

    public enum Shape { BOX, CIRCLE }

    public record ZoneEntry(
            String id,
            String name,
            ZoneTier tier,
            Shape shape,
            int minX,
            int maxX,
            int minZ,
            int maxZ,
            int centerX,
            int centerZ,
            int radius
    ) {
        public boolean contains(int x, int z) {
            return contains(x, z, 0);
        }

        public boolean contains(int x, int z, int buffer) {
            if (shape == Shape.CIRCLE) {
                long dx = (long) x - centerX;
                long dz = (long) z - centerZ;
                long r = (long) radius + buffer;
                return dx * dx + dz * dz <= r * r;
            }
            long dx = Math.max(0L, Math.max((long) minX - x, (long) x - maxX));
            long dz = Math.max(0L, Math.max((long) minZ - z, (long) z - maxZ));
            return dx * dx + dz * dz <= (long) buffer * buffer;
        }

        public long area() {
            if (shape == Shape.CIRCLE) {
                return (long) Math.PI * radius * radius;
            }
            return (long) (maxX - minX + 1) * (maxZ - minZ + 1);
        }
    }

    private final List<ZoneEntry> zones = new ArrayList<>();

    public static ZoneData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                ZoneData::load, ZoneData::new, DATA_NAME);
    }

    public List<ZoneEntry> all() {
        return zones;
    }

    public ZoneEntry byId(String rawId) {
        String key = rawId.toLowerCase(Locale.ROOT);
        for (ZoneEntry z : zones) {
            if (z.id().equals(key)) {
                return z;
            }
        }
        return null;
    }

    public void put(ZoneEntry entry) {
        zones.removeIf(z -> z.id().equals(entry.id()));
        zones.add(entry);
        setDirty();
    }

    public boolean remove(String rawId) {
        String key = rawId.toLowerCase(Locale.ROOT);
        boolean removed = zones.removeIf(z -> z.id().equals(key));
        if (removed) {
            setDirty();
        }
        return removed;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (ZoneEntry z : zones) {
            CompoundTag t = new CompoundTag();
            t.putString("id", z.id());
            t.putString("name", z.name());
            t.putString("tier", z.tier().id());
            t.putString("shape", z.shape().name());
            t.putInt("minX", z.minX());
            t.putInt("maxX", z.maxX());
            t.putInt("minZ", z.minZ());
            t.putInt("maxZ", z.maxZ());
            t.putInt("centerX", z.centerX());
            t.putInt("centerZ", z.centerZ());
            t.putInt("radius", z.radius());
            list.add(t);
        }
        root.put("zones", list);
        return root;
    }

    private static ZoneData load(CompoundTag root) {
        ZoneData data = new ZoneData();
        ListTag list = root.getList("zones", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            ZoneTier tier = ZoneTier.byId(t.getString("tier"));
            if (tier == null) {
                continue;
            }
            Shape shape;
            try {
                shape = Shape.valueOf(t.getString("shape"));
            } catch (IllegalArgumentException ex) {
                shape = Shape.BOX;
            }
            data.zones.add(new ZoneEntry(
                    t.getString("id").toLowerCase(Locale.ROOT),
                    t.getString("name"),
                    tier,
                    shape,
                    t.getInt("minX"),
                    t.getInt("maxX"),
                    t.getInt("minZ"),
                    t.getInt("maxZ"),
                    t.getInt("centerX"),
                    t.getInt("centerZ"),
                    t.getInt("radius")
            ));
        }
        return data;
    }
}
