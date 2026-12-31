package dev.zombieworld.abilities;

import com.mojang.logging.LogUtils;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.config.ConfigTracker;
import net.minecraftforge.fml.config.ModConfig;

public final class SuperbWarfareCompatibility {
    private SuperbWarfareCompatibility() {}

    public static void starting(ServerStartingEvent event) {
        if (!ModList.get().isLoaded("superbwarfare")) {
            return;
        }
        for (ModConfig config : ConfigTracker.INSTANCE.configSets().get(ModConfig.Type.SERVER)) {
            if (!config.getModId().equals("superbwarfare") || !(config.getSpec() instanceof ForgeConfigSpec spec)) {
                continue;
            }
            // This pinned SBW build also has an extra effect that clears blocks separately.
            Object terrain = spec.getValues().get("explosion.explosion_destroy");
            Object extra = spec.getValues().get("explosion.extra_explosion_effect");
            if (terrain instanceof ForgeConfigSpec.BooleanValue destroy && extra instanceof ForgeConfigSpec.BooleanValue effects) {
                if (destroy.get() || effects.get()) {
                    destroy.set(false);
                    effects.set(false);
                    config.save();
                }
                LogUtils.getLogger().info("Superb Warfare terrain destruction disabled in {}.", config.getFileName());
                return;
            }
        }
        LogUtils.getLogger().warn("Could not find the Superb Warfare server explosion settings.");
    }
}
