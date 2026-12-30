package dev.zombieworld.vault;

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
    record Entry(int respawnMinutes, long relockAt) {}

    private final Map<BlockPos, Entry> entries = new HashMap<>();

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
        if (entries.remove(pos) != null) {
            setDirty();
        }
    }

    List<BlockPos> due(long gameTime) {
        return entries.entrySet().stream()
                .filter(e -> e.getValue().relockAt() > 0 && e.getValue().relockAt() <= gameTime)
                .map(Map.Entry::getKey)
                .toList();
    }

    private static VaultData load(CompoundTag root) {
        var data = new VaultData();
        ListTag list = root.getList("vaults", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            data.entries.put(BlockPos.of(tag.getLong("pos")),
                    new Entry(Math.max(0, tag.getInt("respawnMinutes")), Math.max(0, tag.getLong("relockAt"))));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        entries.forEach((pos, entry) -> {
            var tag = new CompoundTag();
            tag.putLong("pos", pos.asLong());
            tag.putInt("respawnMinutes", entry.respawnMinutes());
            tag.putLong("relockAt", entry.relockAt());
            list.add(tag);
        });
        root.put("vaults", list);
        return root;
    }
}
