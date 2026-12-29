package dev.zombieworld.client;

import dev.zombieworld.events.EventManager;
import dev.zombieworld.net.SyncEventZonesPacket;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;

public final class EventHudOverlay implements IGuiOverlay {
    private static final double HUD_RANGE_SQ = 320.0 * 320.0;
    private static final int MAX_CARDS = 3;

    @Override
    public void render(ForgeGui gui, GuiGraphics g, float partialTick, int screenWidth, int screenHeight) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui) {
            return;
        }
        if (!mc.level.dimension().location().equals(EventManager.CITY_ID)) {
            return;
        }
        List<SyncEventZonesPacket.Zone> all = ClientZones.all();
        if (all.isEmpty()) {
            return;
        }

        double px = mc.player.getX();
        double py = mc.player.getY();
        double pz = mc.player.getZ();

        List<SyncEventZonesPacket.Zone> nearby = all.stream()
                .filter(z -> !z.typeId().equals("market"))
                .filter(z -> distSq(px, py, pz, z.x(), z.y(), z.z()) <= HUD_RANGE_SQ)
                .sorted(Comparator.comparingDouble(z -> distSq(px, py, pz, z.x(), z.y(), z.z())))
                .limit(MAX_CARDS)
                .toList();
        if (nearby.isEmpty()) {
            return;
        }

        Font font = mc.font;
        int cardW = 158;
        int cardH = 29;
        int gap = 4;
        int x = screenWidth - cardW - 8;
        int y = 8;

        for (SyncEventZonesPacket.Zone z : nearby) {
            int accent = accentFor(z);
            int dist = (int) Math.round(Math.sqrt(distSq(px, py, pz, z.x(), z.y(), z.z())));

            // Translucent dark tactical card matching ZoneBannerOverlay
            g.fill(x, y, x + cardW, y + cardH, 0x9E0E1214);
            g.fill(x, y, x + 2, y + cardH, accent);
            g.fill(x, y, x + cardW, y + 1, 0x2AFFFFFF);

            // Title (left) + distance (right)
            String title = trim(z.label(), 20);
            String dStr = dist + " м";
            g.drawString(font, title, x + 6, y + 4, 0xFFF2F5F7, true);
            g.drawString(font, dStr, x + cardW - font.width(dStr) - 5, y + 4, accent, true);

            // Status subtitle
            String sub = z.statusText();
            g.drawString(font, trim(sub, 26), x + 6, y + 15, 0xFFB0BEC5, false);

            // Ultra-thin progress strip along bottom edge
            int barW = cardW - 8;
            int fillW = Math.max(0, Math.min(barW, Math.round(barW * z.progress())));
            g.fill(x + 4, y + cardH - 3, x + 4 + barW, y + cardH - 2, 0x55FFFFFF);
            if (fillW > 0) {
                g.fill(x + 4, y + cardH - 3, x + 4 + fillW, y + cardH - 2, accent);
            }

            y += cardH + gap;
        }
    }

    private static int accentFor(SyncEventZonesPacket.Zone z) {
        if (z.state() == SyncEventZonesPacket.STATE_WARNING) {
            return 0xFFF5B429;
        }
        if (z.state() == SyncEventZonesPacket.STATE_SIREN) {
            return 0xFFFF3838;
        }
        if (z.state() == SyncEventZonesPacket.STATE_LOCKED) {
            return 0xFFFF6B2B;
        }
        return switch (z.typeId()) {
            case "convoy" -> 0xFF38C8FF;
            case "sos" -> 0xFFF0F2F5;
            default -> 0xFFFFD626; // gold airdrop open
        };
    }

    private static double distSq(double ax, double ay, double az, double bx, double by, double bz) {
        double dx = ax - bx;
        double dy = ay - by;
        double dz = az - bz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : (text.substring(0, max - 1) + "…");
    }
}
