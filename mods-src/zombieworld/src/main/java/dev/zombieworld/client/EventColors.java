package dev.zombieworld.client;

import dev.zombieworld.events.EventClass;
import dev.zombieworld.net.SyncEventZonesPacket;
import net.minecraft.client.gui.Font;

final class EventColors {
    private EventColors() {}

    static int accent(EventClass kind, int state) {
        if (kind == null) {
            return 0xFF64DC85;
        }
        int base = switch (kind) {
            case C1 -> 0xFF6CE08C;
            case C2 -> 0xFFF8D34B;
            case C3 -> 0xFFFF9B43;
            case C4 -> 0xFFFF535F;
        };
        return switch (state) {
            case SyncEventZonesPacket.STATE_WARNING -> blend(base, 0xFFB0BEC5);
            case SyncEventZonesPacket.STATE_LOCKED -> blend(base, 0xFFBA623D);
            case SyncEventZonesPacket.STATE_SIREN -> blend(base, 0xFFFF3030);
            default -> base;
        };
    }

    private static int blend(int a, int b) {
        return 0xFF000000 | (((a & 0xFEFEFE) >>> 1) + ((b & 0xFEFEFE) >>> 1));
    }

    static int waypoint(EventClass kind, int state) {
        if (kind == null) {
            return 10;
        }
        return switch (kind) {
            case C1 -> state == SyncEventZonesPacket.STATE_UNLOCKED ? 10 : 2;
            case C2 -> state == SyncEventZonesPacket.STATE_UNLOCKED ? 14 : 6;
            case C3 -> state == SyncEventZonesPacket.STATE_SIREN ? 12 : 6;
            case C4 -> state == SyncEventZonesPacket.STATE_WARNING || state == SyncEventZonesPacket.STATE_LOCKED ? 4 : 12;
        };
    }

    static String fitLabel(Font font, String label, int width) {
        if (font.width(label) <= width) {
            return label;
        }
        int status = label.lastIndexOf(" [C");
        if (status < 0) {
            return font.plainSubstrByWidth(label, width);
        }
        String suffix = label.substring(status);
        int prefixWidth = width - font.width("…" + suffix);
        return prefixWidth > 0 ? font.plainSubstrByWidth(label.substring(0, status), prefixWidth) + "…" + suffix
                : font.plainSubstrByWidth(suffix.stripLeading(), width);
    }

    static EventClass fromRadio(String line) {
        int index = line.indexOf("[C");
        return index >= 0 && index + 3 < line.length() && line.charAt(index + 3) == ']'
                ? EventClass.byId(line.substring(index + 1, index + 3)) : null;
    }
}
