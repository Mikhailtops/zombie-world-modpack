package dev.zombieworld.loot;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.fml.ModList;

public final class ClaimProtection {
    public enum State { UNCLAIMED, CLAIMED, UNAVAILABLE }

    private record Access(Method serverApi, Method claimsManager, Method claimAt) {}

    private final boolean installed;
    private final Access access;
    private boolean failureLogged;

    public ClaimProtection() {
        installed = ModList.get().isLoaded("openpartiesandclaims");
        Access resolved = null;
        if (installed) {
            try {
                var api = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
                var manager = api.getMethod("getServerClaimsManager");
                resolved = new Access(api.getMethod("get", MinecraftServer.class), manager,
                        manager.getReturnType().getMethod("get", ResourceLocation.class, BlockPos.class));
            } catch (ReflectiveOperationException | LinkageError incompatible) {
                logFailure(incompatible);
            }
        }
        access = resolved;
    }

    public State at(ServerLevel level, BlockPos pos) {
        if (!installed) {
            return State.UNCLAIMED;
        }
        if (access == null) {
            return State.UNAVAILABLE;
        }
        try {
            Object api = access.serverApi().invoke(null, level.getServer());
            Object manager = api == null ? null : access.claimsManager().invoke(api);
            if (manager == null) {
                return State.UNAVAILABLE;
            }
            Object claim = access.claimAt().invoke(manager, level.dimension().location(), pos);
            return claim == null ? State.UNCLAIMED : State.CLAIMED;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            logFailure(failure);
            return State.UNAVAILABLE;
        }
    }

    private void logFailure(Throwable failure) {
        if (!failureLogged) {
            failureLogged = true;
            LogUtils.getLogger().warn("OPAC claim lookup failed; Zombie World loot writes are blocked when it cannot check a claim.", failure);
        }
    }
}
