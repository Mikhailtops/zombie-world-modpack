package dev.zombieworld.events;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import net.minecraftforge.fml.loading.FMLPaths;

record EventConfig(
        boolean enabled,
        int minOnlinePlayers,
        int cooldownMinMinutes,
        int cooldownMaxMinutes,
        int warningSeconds,
        int airdropUnlockSeconds,
        int cleanupMinutes,
        int cityMinX,
        int cityMaxX,
        int cityMinZ,
        int cityMaxZ,
        int nearPlayerMinBlocks,
        int nearPlayerMaxBlocks
) {
    static final EventConfig DEFAULT = new EventConfig(
            true, 2, 60, 90, 180, 60, 35,
            -4800, 2800, -6400, 3300,
            80, 220
    );

    static EventConfig load() {
        var file = FMLPaths.CONFIGDIR.get().resolve("zombieworld-events.json");
        if (!Files.exists(file)) {
            return DEFAULT;
        }
        try (var reader = Files.newBufferedReader(file)) {
            var json = JsonParser.parseReader(reader).getAsJsonObject();
            boolean enabled = bool(json, "enabled", DEFAULT.enabled);
            int minOnline = Math.max(1, num(json, "minOnlinePlayers", DEFAULT.minOnlinePlayers));
            int cdMin = Math.max(1, num(json, "cooldownMinMinutes", DEFAULT.cooldownMinMinutes));
            int cdMax = Math.max(cdMin, num(json, "cooldownMaxMinutes", DEFAULT.cooldownMaxMinutes));
            int warn = Math.max(0, num(json, "warningSeconds", DEFAULT.warningSeconds));
            int unlock = Math.max(0, num(json, "airdropUnlockSeconds", DEFAULT.airdropUnlockSeconds));
            int cleanup = Math.max(1, num(json, "cleanupMinutes", DEFAULT.cleanupMinutes));
            int minX = num(json, "cityMinX", DEFAULT.cityMinX);
            int maxX = Math.max(minX + 64, num(json, "cityMaxX", DEFAULT.cityMaxX));
            int minZ = num(json, "cityMinZ", DEFAULT.cityMinZ);
            int maxZ = Math.max(minZ + 64, num(json, "cityMaxZ", DEFAULT.cityMaxZ));
            int nearMin = Math.max(24, num(json, "nearPlayerMinBlocks", DEFAULT.nearPlayerMinBlocks));
            int nearMax = Math.max(nearMin + 16, num(json, "nearPlayerMaxBlocks", DEFAULT.nearPlayerMaxBlocks));
            return new EventConfig(enabled, minOnline, cdMin, cdMax, warn, unlock, cleanup,
                    minX, maxX, minZ, maxZ, nearMin, nearMax);
        } catch (IOException | RuntimeException ex) {
            LogUtils.getLogger().warn("Invalid zombieworld-events.json; using defaults.");
            return DEFAULT;
        }
    }

    private static boolean bool(com.google.gson.JsonObject json, String key, boolean fallback) {
        return json.has(key) ? json.get(key).getAsBoolean() : fallback;
    }

    private static int num(com.google.gson.JsonObject json, String key, int fallback) {
        return json.has(key) ? json.get(key).getAsInt() : fallback;
    }
}
