package dev.zombieworld.loot;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.regex.Pattern;
import net.minecraftforge.fml.loading.FMLPaths;

record LootConfig(long cooldownTicks, boolean clearBeforeRefill,
                  boolean replaceAuthoredWildChests, boolean protectWrittenBooks) {
    static final LootConfig DEFAULT = new LootConfig(24000, true, true, true);
    private static final Pattern DURATION = Pattern.compile("([0-9]+)([mhd]?)", Pattern.CASE_INSENSITIVE);

    static long parseDuration(String duration) {
        var match = DURATION.matcher(duration);
        if (!match.matches()) {
            throw new IllegalArgumentException("Use positive ticks or a duration like 30m, 2h or 1d.");
        }
        long unit = switch (Character.toLowerCase(match.group(2).isEmpty() ? 't' : match.group(2).charAt(0))) {
            case 'm' -> 1200;
            case 'h' -> 72000;
            case 'd' -> 24000;
            default -> 1;
        };
        long ticks = Math.multiplyExact(Long.parseLong(match.group(1)), unit);
        if (ticks <= 0) {
            throw new IllegalArgumentException("Cooldown must be positive.");
        }
        return ticks;
    }

    static LootConfig load() {
        var file = FMLPaths.CONFIGDIR.get().resolve("zombieworld-loot.json");
        if (!Files.exists(file)) {
            return DEFAULT;
        }
        try (var reader = Files.newBufferedReader(file)) {
            var json = JsonParser.parseReader(reader).getAsJsonObject();
            long cooldown = json.has("defaultCooldown")
                    ? parseDuration(json.get("defaultCooldown").getAsString()) : DEFAULT.cooldownTicks();
            boolean clear = json.has("clearBeforeRefill")
                    ? json.get("clearBeforeRefill").getAsBoolean() : DEFAULT.clearBeforeRefill();
            boolean replaceAuthored = json.has("replaceAuthoredWildChests")
                    ? json.get("replaceAuthoredWildChests").getAsBoolean() : DEFAULT.replaceAuthoredWildChests();
            boolean protectBooks = json.has("protectWrittenBooks")
                    ? json.get("protectWrittenBooks").getAsBoolean() : DEFAULT.protectWrittenBooks();
            return new LootConfig(cooldown, clear, replaceAuthored, protectBooks);
        } catch (IOException | RuntimeException invalid) {
            LogUtils.getLogger().warn("Invalid zombieworld-loot.json; using safe defaults with clearing disabled.");
            return new LootConfig(DEFAULT.cooldownTicks(), false, false, true);
        }
    }
}
