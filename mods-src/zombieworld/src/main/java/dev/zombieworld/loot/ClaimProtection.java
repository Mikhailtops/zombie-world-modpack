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

    private record Access(Method serverApi, Method claimsManager, Method claimAt, Method claimOwner) {}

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
                var claimAt = manager.getReturnType().getMethod("get", ResourceLocation.class, BlockPos.class);
                resolved = new Access(api.getMethod("get", MinecraftServer.class), manager, claimAt,
                        claimAt.getReturnType().getMethod("getPlayerId"));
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
            return claim(level, pos) == null ? State.UNCLAIMED : State.CLAIMED;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            logFailure(failure);
            return State.UNAVAILABLE;
        }
    }

    public boolean allowsOwner(ServerLevel level, BlockPos pos, java.util.UUID owner) {
        if (!installed) return true;
        if (access == null) return false;
        try {
            Object claim = claim(level, pos);
            return claim == null || owner.equals(access.claimOwner().invoke(claim));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            logFailure(failure);
            return false;
        }
    }

    private Object claim(ServerLevel level, BlockPos pos) throws ReflectiveOperationException {
        Object api = access.serverApi().invoke(null, level.getServer());
        Object manager = api == null ? null : access.claimsManager().invoke(api);
        if (manager == null) throw new IllegalStateException("OPAC claims manager unavailable");
        return access.claimAt().invoke(manager, level.dimension().location(), pos);
    }

    private void logFailure(Throwable failure) {
        if (!failureLogged) {
            failureLogged = true;
            LogUtils.getLogger().warn("OPAC claim lookup failed; Zombie World loot writes are blocked when it cannot check a claim.", failure);
        }
    }
}
