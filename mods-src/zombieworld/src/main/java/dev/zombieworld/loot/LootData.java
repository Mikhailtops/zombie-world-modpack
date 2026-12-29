package dev.zombieworld.loot;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

final class LootData extends SavedData {
    private final Map<Location, LootMark> marks = new HashMap<>();
    private final Set<Location> playerPlaced = new HashSet<>();

    record Location(ResourceLocation dimension, long pos) {
        static Location at(ServerLevel level, BlockPos pos) {
            return new Location(level.dimension().location(), pos.asLong());
        }

        static Location load(CompoundTag tag) {
            var dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            return dimension == null || !tag.contains("pos", Tag.TAG_LONG)
                    ? null : new Location(dimension, tag.getLong("pos"));
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putString("dimension", dimension.toString());
            tag.putLong("pos", pos);
            return tag;
        }
    }

    static LootData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage()
                .computeIfAbsent(LootData::load, LootData::new, "zombieworld_loot");
    }

    static LootData load(CompoundTag root) {
        var data = new LootData();
        var marks = root.getList("marks", Tag.TAG_COMPOUND);
        for (int i = 0; i < marks.size(); i++) {
            CompoundTag tag = marks.getCompound(i);
            var location = Location.load(tag);
            var pool = ResourceLocation.tryParse(tag.getString("pool"));
            long cooldown = tag.getLong("cooldownTicks");
            if (location == null || pool == null || cooldown <= 0) {
                continue;
            }
            LootMark.Rarity rarity;
            try {
                rarity = LootMark.Rarity.valueOf(tag.getString("rarity").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                rarity = LootMark.Rarity.COMMON;
            }
            long last = tag.contains("lastRefillGameTime", Tag.TAG_LONG)
                    ? tag.getLong("lastRefillGameTime") : LootMark.NEVER_FILLED;
            data.marks.put(location, new LootMark(pool, cooldown, last, rarity,
                    tag.getString("customName"), tag.getBoolean("lockedPool")));
        }
        var placed = root.getList("playerPlaced", Tag.TAG_COMPOUND);
        for (int i = 0; i < placed.size(); i++) {
            var location = Location.load(placed.getCompound(i));
            if (location != null) {
                data.playerPlaced.add(location);
            }
        }
        return data;
    }

    LootMark markAt(Location location) {
        return marks.get(location);
    }

    void put(Location location, LootMark mark) {
        marks.put(location, mark);
        setDirty();
    }

    boolean unmark(Location location) {
        if (marks.remove(location) == null) {
            return false;
        }
        setDirty();
        return true;
    }

    boolean isPlayerPlaced(Location location) {
        return playerPlaced.contains(location);
    }

    void recordPlacement(Location location) {
        if (playerPlaced.add(location)) {
            setDirty();
        }
        unmark(location);
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        var entries = new ListTag();
        marks.forEach((location, mark) -> {
            var tag = location.save();
            tag.putString("pool", mark.pool().toString());
            tag.putLong("cooldownTicks", mark.cooldownTicks());
            tag.putLong("lastRefillGameTime", mark.lastRefillGameTime());
            tag.putString("rarity", mark.rarity().id());
            if (!mark.customName().isEmpty()) {
                tag.putString("customName", mark.customName());
            }
            tag.putBoolean("lockedPool", mark.lockedPool());
            entries.add(tag);
        });
        var placed = new ListTag();
        playerPlaced.forEach(location -> placed.add(location.save()));
        root.put("marks", entries);
        root.put("playerPlaced", placed);
        return root;
    }
}
