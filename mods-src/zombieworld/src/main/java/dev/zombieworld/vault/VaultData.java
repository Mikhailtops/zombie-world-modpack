package dev.zombieworld.vault;

import dev.zombieworld.blocks.VaultTier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

final class VaultData extends SavedData {
    record Entry(int respawnMinutes, long relockAt, long emptySince) {
        Entry(int respawnMinutes, long relockAt) {
            this(respawnMinutes, relockAt, -1);
        }
    }

    record Rotation(VaultTier tier, BlockPos previous, int minutes, long spawnAt) {}

    private final Map<BlockPos, Entry> entries = new HashMap<>();
    private final Map<BlockPos, VaultTier> points = new HashMap<>();
    private final Map<BlockPos, VaultTier> active = new HashMap<>();
    private final List<Rotation> rotations = new ArrayList<>();

    static VaultData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(VaultData::load, VaultData::new, "zombieworld_vaults");
    }

    Entry get(BlockPos pos) {
        return entries.getOrDefault(pos, new Entry(Vaults.defaultRespawnMinutes(), 0));
    }

    void put(BlockPos pos, Entry entry) {
        entries.put(pos.immutable(), entry);
        setDirty();
    }

    void remove(BlockPos pos) {
        boolean entryRemoved = entries.remove(pos) != null;
        if (active.remove(pos) != null || entryRemoved) {
            setDirty();
        }
    }

    List<BlockPos> monitored() {
        return List.copyOf(entries.keySet());
    }

    Map<BlockPos, VaultTier> points() {
        return Map.copyOf(points);
    }

    boolean hasPool(VaultTier tier) {
        return points.containsValue(tier);
    }

    boolean addPoint(BlockPos pos, VaultTier tier) {
        if (points.putIfAbsent(pos.immutable(), tier) != null) {
            return false;
        }
        setDirty();
        return true;
    }

    void trackPlacement(BlockPos pos, VaultTier tier) {
        if (points.get(pos) == tier) {
            if (active.put(pos.immutable(), tier) != tier) {
                setDirty();
            }
        } else if (active.remove(pos) != null) {
            setDirty();
        }
    }

    long activeCount(VaultTier tier) {
        return active.values().stream().filter(value -> value == tier).count();
    }

    void enqueue(Rotation rotation) {
        rotations.add(rotation);
        setDirty();
    }

    List<Rotation> dueRotations(long time) {
        return rotations.stream().filter(rotation -> rotation.spawnAt() <= time).toList();
    }

    void finish(Rotation rotation) {
        rotations.remove(rotation);
        setDirty();
    }

    int clearPool() {
        int count = points.size();
        points.clear();
        active.clear();
        rotations.clear();
        setDirty();
        return count;
    }

    private static VaultData load(CompoundTag root) {
        var data = new VaultData();
        ListTag list = root.getList("vaults", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            data.entries.put(BlockPos.of(tag.getLong("pos")),
                    new Entry(Math.max(0, tag.getInt("respawnMinutes")), Math.max(0, tag.getLong("relockAt")),
                            tag.contains("emptySince", Tag.TAG_LONG) ? tag.getLong("emptySince") : -1));
        }
        readPoints(root, "pool", data.points);
        readPoints(root, "active", data.active);
        ListTag pending = root.getList("rotations", Tag.TAG_COMPOUND);
        for (int i = 0; i < pending.size(); i++) {
            CompoundTag tag = pending.getCompound(i);
            VaultTier tier = readTier(tag);
            if (tier != null) {
                data.rotations.add(new Rotation(tier, BlockPos.of(tag.getLong("pos")),
                        Math.max(0, tag.getInt("respawnMinutes")), tag.getLong("spawnAt")));
            }
        }
        return data;
    }

    private static VaultTier readTier(CompoundTag tag) {
        for (VaultTier tier : VaultTier.values()) {
            if (tier.getSerializedName().equals(tag.getString("tier"))) {
                return tier;
            }
        }
        return null;
    }

    private static void readPoints(CompoundTag root, String key, Map<BlockPos, VaultTier> target) {
        ListTag list = root.getList(key, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            VaultTier tier = readTier(tag);
            if (tier != null) {
                target.put(BlockPos.of(tag.getLong("pos")), tier);
            }
        }
    }

    private static CompoundTag pointTag(BlockPos pos, VaultTier tier) {
        var tag = new CompoundTag();
        tag.putLong("pos", pos.asLong());
        tag.putString("tier", tier.getSerializedName());
        return tag;
    }

    private static ListTag savePoints(Map<BlockPos, VaultTier> points) {
        var list = new ListTag();
        points.forEach((pos, tier) -> list.add(pointTag(pos, tier)));
        return list;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        entries.forEach((pos, entry) -> {
            var tag = new CompoundTag();
            tag.putLong("pos", pos.asLong());
            tag.putInt("respawnMinutes", entry.respawnMinutes());
            tag.putLong("relockAt", entry.relockAt());
            tag.putLong("emptySince", entry.emptySince());
            list.add(tag);
        });
        root.put("vaults", list);
        root.put("pool", savePoints(points));
        root.put("active", savePoints(active));
        var pending = new ListTag();
        for (Rotation rotation : rotations) {
            var tag = pointTag(rotation.previous(), rotation.tier());
            tag.putInt("respawnMinutes", rotation.minutes());
            tag.putLong("spawnAt", rotation.spawnAt());
            pending.add(tag);
        }
        root.put("rotations", pending);
        return root;
    }
}
