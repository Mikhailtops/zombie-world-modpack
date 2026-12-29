package dev.zombieworld.client;

import com.mojang.logging.LogUtils;
import dev.zombieworld.net.SyncEventZonesPacket;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import net.minecraftforge.fml.ModList;

final class ClientEventWaypoints {
    private static final String PREFIX = "ZW:";

    private ClientEventWaypoints() {}

    static void sync(List<SyncEventZonesPacket.Zone> zones) {
        if (!ModList.get().isLoaded("xaerominimap")) {
            return;
        }
        try {
            Class<?> sessionCls = Class.forName("xaero.common.XaeroMinimapSession");
            Object session = sessionCls.getMethod("getCurrentSession").invoke(null);
            if (session == null) {
                return;
            }
            Object wm = sessionCls.getMethod("getWaypointsManager").invoke(session);
            if (wm == null) {
                return;
            }
            Object world = wm.getClass().getMethod("getCurrentWorld").invoke(wm);
            if (world == null) {
                return;
            }
            Object set = world.getClass().getMethod("getCurrentSet").invoke(world);
            if (set == null) {
                return;
            }
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) set.getClass().getMethod("getList").invoke(set);
            if (list == null) {
                return;
            }

            Class<?> wpCls = Class.forName("xaero.common.minimap.waypoints.Waypoint");
            Method getName = wpCls.getMethod("getName");

            list.removeIf(wp -> {
                try {
                    String n = (String) getName.invoke(wp);
                    return n != null && n.startsWith(PREFIX);
                } catch (Throwable ignored) {
                    return false;
                }
            });

            Constructor<?> ctor = wpCls.getConstructor(
                    int.class, int.class, int.class, String.class, String.class, int.class, int.class, boolean.class);
            for (SyncEventZonesPacket.Zone z : zones) {
                int bx = (z.chunkX() << 4) + 8;
                int bz = (z.chunkZ() << 4) + 8;
                int color = switch (z.typeId()) {
                    case "wave" -> 4;    // red
                    case "sos" -> 15;    // white
                    case "convoy" -> 11; // aqua
                    case "market" -> 10; // green
                    default -> z.state() == SyncEventZonesPacket.STATE_LOCKED ? 6 : 14; // gold / yellow
                };
                String sym = switch (z.typeId()) {
                    case "wave" -> "!";
                    case "sos" -> "+";
                    case "convoy" -> "K";
                    case "market" -> "$";
                    default -> "A";
                };
                Object wp = ctor.newInstance(bx, 88, bz, PREFIX + z.label(), sym, color, 0, true);
                list.add(wp);
            }
            // Notify Xaero's Minimap & World Map so waypoints appear/disappear immediately!
            wm.getClass().getMethod("updateWaypoints").invoke(wm);
        } catch (Throwable ex) {
            LogUtils.getLogger().warn("Could not sync Zombie World auto-waypoints with Xaero's Minimap: {}", ex.toString());
        }
    }

    static void clear() {
        sync(List.of());
    }
}
