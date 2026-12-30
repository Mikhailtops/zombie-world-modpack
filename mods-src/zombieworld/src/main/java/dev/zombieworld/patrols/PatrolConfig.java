package dev.zombieworld.patrols;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.zones.ZoneTier;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraftforge.fml.loading.FMLPaths;

public record PatrolConfig(boolean enabled, int maxGlobalPatrols, int maxPatrolsNearPlayer, int nearPlayerRadiusBlocks,
                           int spawnIntervalMinSeconds, int spawnIntervalMaxSeconds, int spawnMinDistance,
                           int spawnMaxDistance, int lifetimeMinutes, int combatGraceMinutes, int despawnNoPlayersRadius,
                           int despawnNoPlayersSeconds, int waypointCount, int waypointMinStep, int waypointMaxStep,
                           int safeZoneBufferBlocks, int roamingBanditFriendlyRep, int banditKillsRepPenalty,
                           List<List<String>> c4BlackDawnWaves, Map<ZoneTier, Tier> tiers) {
    public static final PatrolConfig DISABLED = new PatrolConfig(false, 4, 2, 180, 180, 300, 55, 110,
            8, 2, 140, 60, 3, 25, 45, 24, 25, 3, List.of(), Map.of());

    public record Tier(int minSize, int maxSize, Map<Faction, Integer> weights, Map<Faction, List<String>> presets) {
        Faction choose(Random random) {
            int roll = random.nextInt(weights.values().stream().mapToInt(Integer::intValue).sum());
            for (Faction faction : Faction.values()) {
                roll -= weights.get(faction);
                if (roll < 0) {
                    return faction;
                }
            }
            throw new IllegalStateException("Empty patrol selection");
        }

        public List<String> members(Faction faction, int size, Random random) {
            var candidates = presets.get(faction);
            var bag = new ArrayList<String>();
            var members = new ArrayList<String>(size);
            for (int i = 0; i < size; i++) {
                if (bag.isEmpty()) {
                    bag.addAll(candidates);
                }
                members.add(bag.remove(random.nextInt(bag.size())));
            }
            return members;
        }
    }

    public static PatrolConfig load() {
        var path = FMLPaths.CONFIGDIR.get().resolve("zombieworld-patrols.json");
        try (var reader = Files.newBufferedReader(path)) {
            var root = JsonParser.parseReader(reader).getAsJsonObject();
            int intervalMin = num(root, "spawnIntervalMinSeconds", 1, 3600);
            int spawnMin = num(root, "spawnMinDistance", 1, 160);
            int stepMin = num(root, "waypointMinStep", 1, 160);
            var waves = root.getAsJsonObject("c4BlackDawnWaves");
            var rawTiers = root.getAsJsonObject("tiers");
            var tiers = new EnumMap<ZoneTier, Tier>(ZoneTier.class);
            for (ZoneTier tier : List.of(ZoneTier.T1, ZoneTier.T2, ZoneTier.T3)) {
                var source = rawTiers.getAsJsonObject(tier.name());
                int min = num(source, "minSize", 1, 12);
                int max = num(source, "maxSize", min, 12);
                var weights = new EnumMap<Faction, Integer>(Faction.class);
                var presets = new EnumMap<Faction, List<String>>(Faction.class);
                for (Faction faction : Faction.values()) {
                    weights.put(faction, num(source.getAsJsonObject("weights"), faction.id(), 0, 1000));
                    presets.put(faction, presets(source.getAsJsonObject("presets"), faction.id()));
                }
                if (weights.values().stream().noneMatch(w -> w > 0)) {
                    throw new IllegalArgumentException("Empty weights for " + tier);
                }
                tiers.put(tier, new Tier(min, max, Map.copyOf(weights), Map.copyOf(presets)));
            }
            var config = new PatrolConfig(root.get("enabled").getAsBoolean(), num(root, "maxGlobalPatrols", 0, 32),
                    num(root, "maxPatrolsNearPlayer", 0, 32), num(root, "nearPlayerRadiusBlocks", 1, 512),
                    intervalMin, num(root, "spawnIntervalMaxSeconds", intervalMin, 3600), spawnMin,
                    num(root, "spawnMaxDistance", spawnMin, 160), num(root, "lifetimeMinutes", 1, 120),
                    num(root, "combatGraceMinutes", 0, 30), num(root, "despawnNoPlayersRadius", 1, 512),
                    num(root, "despawnNoPlayersSeconds", 1, 3600), num(root, "waypointCount", 1, 12),
                    stepMin, num(root, "waypointMaxStep", stepMin, 160), num(root, "safeZoneBufferBlocks", 0, 160),
                    num(root, "roamingBanditFriendlyRep", -100, 100), num(root, "banditKillsRepPenalty", 0, 100),
                    List.of(presets(waves, "wave1"), presets(waves, "wave2")), Map.copyOf(tiers));
            LogUtils.getLogger().info("Loaded zombieworld-patrols.json: {} tiers, max {} patrols, C4 waves {} / {}.",
                    tiers.size(), config.maxGlobalPatrols(), config.c4BlackDawnWaves().get(0).size(),
                    config.c4BlackDawnWaves().get(1).size());
            return config;
        } catch (IOException | RuntimeException invalid) {
            LogUtils.getLogger().warn("Cannot load zombieworld-patrols.json. Patrol and preset events are disabled: {}",
                    invalid.toString());
            return DISABLED;
        }
    }

    private static List<String> presets(JsonObject json, String field) {
        var array = json.getAsJsonArray(field);
        if (array.isEmpty() || array.size() > 24) {
            throw new IllegalArgumentException("Invalid preset list " + field);
        }
        var list = new ArrayList<String>();
        for (var element : array) {
            String id = element.getAsString();
            if (!EasyNpcSpawner.validId(id)) {
                throw new IllegalArgumentException("Invalid preset id " + id);
            }
            list.add(id);
        }
        return List.copyOf(list);
    }

    private static int num(JsonObject json, String field, int min, int max) {
        int val = json.get(field).getAsBigDecimal().intValueExact();
        if (val < min || val > max) {
            throw new IllegalArgumentException("Invalid value for " + field);
        }
        return val;
    }
}
