package dev.zombieworld.client;

import dev.zombieworld.net.SyncEventZonesPacket;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraftforge.fml.ModList;

final class ClientEventWaypoints {
    private static final String PREFIX = "ZW:";
    private static final Map<String, Object> TRACKED = new ConcurrentHashMap<>();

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

            // Remove old auto-created ZW waypoints cleanly
            list.removeIf(wp -> {
                try {
                    String n = (String) getName.invoke(wp);
                    return n != null && n.startsWith(PREFIX);
                } catch (Throwable ignored) {
                    return false;
                }
            });
            TRACKED.clear();

            // Add fresh waypoints for every active event/drop (no manual commands!)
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
                    default -> z.state() == SyncEventZonesPacket.STATE_LOCKED ? 12 : 14; // red-light / yellow
                };
                String sym = switch (z.typeId()) {
                    case "wave" -> "!";
                    case "sos" -> "+";
                    case "convoy" -> "K";
                    case "market" -> "$";
                    default -> "A";
                };
                String name = PREFIX + z.label();
                Object wp = ctor.newInstance(bx, 90, bz, name, sym, color, 0, true);
                list.add(wp);
                TRACKED.put(name, wp);
            }
        } catch (Throwable ignored) {
            // Gracefully skip if Xaero's Minimap session isn't ready yet or API differs
        }
    }

    static void clear() {
        sync(List.of());
    }
}
