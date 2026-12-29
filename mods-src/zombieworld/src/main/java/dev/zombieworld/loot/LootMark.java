package dev.zombieworld.loot;

import java.util.Locale;
import net.minecraft.resources.ResourceLocation;

record LootMark(ResourceLocation pool, long cooldownTicks, long lastRefillGameTime, Rarity rarity,
                String customName, boolean lockedPool) {
    static final long NEVER_FILLED = -1;

    enum Rarity {
        COMMON, RARE, MILITARY;

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    long remaining(long gameTime) {
        if (lastRefillGameTime == NEVER_FILLED) {
            return 0;
        }
        return cooldownTicks - Math.min(cooldownTicks, Math.max(0, gameTime - lastRefillGameTime));
    }

    LootMark filledAt(long gameTime) {
        return new LootMark(pool, cooldownTicks, gameTime, rarity, customName, lockedPool);
    }
}
