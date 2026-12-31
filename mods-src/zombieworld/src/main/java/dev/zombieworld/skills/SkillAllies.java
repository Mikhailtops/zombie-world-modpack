package dev.zombieworld.skills;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;

final class SkillAllies {
    private static final Map<UUID, Long> recentPvp = new HashMap<>();

    private record Opac(Method api, Method manager, Method party, Method id, Method ally) {
        static Opac find() {
            try {
                var type = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
                var manager = type.getMethod("getPartyManager");
                var party = manager.getReturnType().getMethod("getPartyByMember", UUID.class);
                return new Opac(type.getMethod("get", MinecraftServer.class), manager, party,
                        party.getReturnType().getMethod("getId"), party.getReturnType().getMethod("isAlly", UUID.class));
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                LogUtils.getLogger().warn("OPAC party lookup unavailable for skills.", unavailable);
                return null;
            }
        }

        boolean allied(ServerPlayer player, ServerPlayer other) throws ReflectiveOperationException {
            Object parties = manager.invoke(api.invoke(null, player.server));
            Object first = party.invoke(parties, player.getUUID());
            Object second = party.invoke(parties, other.getUUID());
            if (first == null || second == null) {
                return false;
            }
            var firstId = id.invoke(first);
            var secondId = id.invoke(second);
            return firstId.equals(secondId) || (boolean) ally.invoke(first, secondId);
        }
    }

    private static final class OptionalOpac {
        static final boolean INSTALLED = ModList.get().isLoaded("openpartiesandclaims");
        static final Opac ACCESS = INSTALLED ? Opac.find() : null;
    }

    private SkillAllies() {}

    static boolean allied(ServerPlayer player, ServerPlayer other) {
        if (player == other || other.isSpectator() || !other.isAlive()) {
            return false;
        }
        if (OptionalOpac.INSTALLED) {
            var access = OptionalOpac.ACCESS;
            try {
                return access != null && access.allied(player, other);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return false;
            }
        }
        if (player.isAlliedTo(other)) {
            return true;
        }
        if (player.getTeam() != null && other.getTeam() != null) {
            return false;
        }
        long now = Skills.now(player);
        return recentPvp.getOrDefault(player.getUUID(), 0L) <= now && recentPvp.getOrDefault(other.getUUID(), 0L) <= now;
    }

    static void recordPvp(ServerPlayer player, ServerPlayer other) {
        if (player != other && !OptionalOpac.INSTALLED) {
            long until = Skills.now(player) + 400;
            recentPvp.put(player.getUUID(), until);
            recentPvp.put(other.getUUID(), until);
        }
    }

    static void clear() {
        recentPvp.clear();
    }
}
