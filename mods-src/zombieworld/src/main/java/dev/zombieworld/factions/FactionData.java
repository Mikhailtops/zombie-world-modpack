package dev.zombieworld.factions;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

public final class FactionData extends SavedData {
    public static final String DATA_NAME = "zombieworld_factions";
    public static final String DEFAULT_SCOPE = "default";
    public static final int MIN_SCORE = -100;
    public static final int MAX_SCORE = 100;

    private final Map<String, EnumMap<Faction, Integer>> scores = new HashMap<>();

    public static FactionData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                FactionData::load, FactionData::new, DATA_NAME);
    }

    public static int clamp(int value) {
        return Math.max(MIN_SCORE, Math.min(MAX_SCORE, value));
    }

    public int getScore(Faction faction) {
        return getScore(DEFAULT_SCOPE, faction);
    }

    public int getScore(String scope, Faction faction) {
        var map = scores.get(scope);
        if (map == null || !map.containsKey(faction)) {
            return DEFAULT_SCOPE.equals(scope) ? faction.defaultScore() : getScore(faction);
        }
        return map.get(faction);
    }

    public int getPlayerScore(ServerPlayer player, Faction faction) {
        return getScore(player.getStringUUID(), faction);
    }

    public int setScore(Faction faction, int value) {
        return setScore(DEFAULT_SCOPE, faction, value);
    }

    public int setScore(String scope, Faction faction, int value) {
        int clamped = clamp(value);
        scores.computeIfAbsent(scope, k -> new EnumMap<>(Faction.class)).put(faction, clamped);
        setDirty();
        return clamped;
    }

    public int addScore(Faction faction, int delta) {
        return addScore(DEFAULT_SCOPE, faction, delta);
    }

    public int addScore(String scope, Faction faction, int delta) {
        return setScore(scope, faction, getScore(scope, faction) + delta);
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        CompoundTag scopesTag = new CompoundTag();
        for (var scopeEntry : scores.entrySet()) {
            CompoundTag factionTag = new CompoundTag();
            for (var entry : scopeEntry.getValue().entrySet()) {
                factionTag.putInt(entry.getKey().id(), entry.getValue());
            }
            scopesTag.put(scopeEntry.getKey(), factionTag);
        }
        root.put("scopes", scopesTag);
        return root;
    }

    private static FactionData load(CompoundTag root) {
        FactionData data = new FactionData();
        CompoundTag scopesTag = root.getCompound("scopes");
        for (String scope : scopesTag.getAllKeys()) {
            CompoundTag factionTag = scopesTag.getCompound(scope);
            EnumMap<Faction, Integer> map = new EnumMap<>(Faction.class);
            for (Faction faction : Faction.values()) {
                if (factionTag.contains(faction.id())) {
                    map.put(faction, clamp(factionTag.getInt(faction.id())));
                }
            }
            if (!map.isEmpty()) {
                data.scores.put(scope, map);
            }
        }
        return data;
    }
}
