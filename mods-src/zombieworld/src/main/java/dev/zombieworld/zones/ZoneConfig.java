package dev.zombieworld.zones;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import net.minecraftforge.fml.loading.FMLPaths;

public record ZoneConfig(
        int centerX,
        int centerZ,
        int t1Radius,
        int t2Radius,
        boolean showRingOverlay,
        double t2HealthBonus,
        double t2SpeedBonus,
        double t3HealthBonus,
        double t3SpeedBonus
) {
    public static final ZoneConfig DEFAULT = new ZoneConfig(
            117, 237, 900, 2200, true,
            4.0, 0.015, 12.0, 0.035
    );

    public static ZoneConfig load() {
        var file = FMLPaths.CONFIGDIR.get().resolve("zombieworld-zones.json");
        if (!Files.exists(file)) {
            return DEFAULT;
        }
        try (var reader = Files.newBufferedReader(file)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            int cx = num(json, "centerX", DEFAULT.centerX);
            int cz = num(json, "centerZ", DEFAULT.centerZ);
            int r1 = Math.max(64, num(json, "t1Radius", DEFAULT.t1Radius));
            int r2 = Math.max(r1 + 128, num(json, "t2Radius", DEFAULT.t2Radius));
            boolean overlay = !json.has("showRingOverlay") || json.get("showRingOverlay").getAsBoolean();
            double t2Hp = Math.max(0.0, dbl(json, "t2HealthBonus", DEFAULT.t2HealthBonus));
            double t2Spd = Math.max(0.0, dbl(json, "t2SpeedBonus", DEFAULT.t2SpeedBonus));
            double t3Hp = Math.max(0.0, dbl(json, "t3HealthBonus", DEFAULT.t3HealthBonus));
            double t3Spd = Math.max(0.0, dbl(json, "t3SpeedBonus", DEFAULT.t3SpeedBonus));
            return new ZoneConfig(cx, cz, r1, r2, overlay, t2Hp, t2Spd, t3Hp, t3Spd);
        } catch (IOException | RuntimeException ex) {
            LogUtils.getLogger().warn("Invalid zombieworld-zones.json; using defaults.");
            return DEFAULT;
        }
    }

    private static int num(JsonObject json, String key, int fallback) {
        return json.has(key) ? json.get(key).getAsInt() : fallback;
    }

    private static double dbl(JsonObject json, String key, double fallback) {
        return json.has(key) ? json.get(key).getAsDouble() : fallback;
    }
}
