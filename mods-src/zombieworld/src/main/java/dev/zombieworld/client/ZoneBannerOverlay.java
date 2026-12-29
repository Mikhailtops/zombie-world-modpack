package dev.zombieworld.client;

import dev.zombieworld.net.ZoneEnterPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;

public final class ZoneBannerOverlay implements IGuiOverlay {
    private static final long FADE_IN_MS = 350L;
    private static final long HOLD_MS = 2600L;
    private static final long FADE_OUT_MS = 650L;
    private static final long TOTAL_MS = FADE_IN_MS + HOLD_MS + FADE_OUT_MS;

    private static volatile String zoneName = "";
    private static volatile String tierLabel = "";
    private static volatile int accentColor = 0xFF6CE07F;
    private static volatile long startMs = 0L;

    public static void trigger(ZoneEnterPacket pkt) {
        zoneName = pkt.zoneName;
        tierLabel = pkt.tierLabel;
        accentColor = pkt.accentColor;
        startMs = System.currentTimeMillis();
        float pitch = pkt.safe ? 1.25f : 0.78f;
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME.value(), pitch, 0.35f));
    }

    public static void clear() {
        startMs = 0L;
    }

    @Override
    public void render(ForgeGui gui, GuiGraphics g, float partialTick, int screenWidth, int screenHeight) {
        long start = startMs;
        if (start == 0L) {
            return;
        }
        long elapsed = System.currentTimeMillis() - start;
        if (elapsed >= TOTAL_MS) {
            startMs = 0L;
            return;
        }

        float alpha;
        float slide;
        if (elapsed < FADE_IN_MS) {
            float t = elapsed / (float) FADE_IN_MS;
            alpha = t;
            slide = (1.0f - t) * -10.0f;
        } else if (elapsed < FADE_IN_MS + HOLD_MS) {
            alpha = 1.0f;
            slide = 0.0f;
        } else {
            float t = (elapsed - FADE_IN_MS - HOLD_MS) / (float) FADE_OUT_MS;
            alpha = Math.max(0.0f, 1.0f - t);
            slide = t * -6.0f;
        }

        int aBg = Math.min(255, Math.round(165 * alpha));
        int aLine = Math.min(255, Math.round(245 * alpha));
        int aText = Math.min(255, Math.round(255 * alpha));
        if (aText < 8) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        String upperTier = tierLabel.toUpperCase();
        String upperName = zoneName.toUpperCase();

        int tierW = font.width(upperTier);
        int nameW = Math.round(font.width(upperName) * 1.25f);
        int boxW = Math.max(170, Math.max(tierW, nameW) + 36);
        int boxH = 38;
        int x = (screenWidth - boxW) / 2;
        int y = Math.round(34 + slide);

        int bgCol = (aBg << 24) | 0x0E1214;
        int accentCol = (aLine << 24) | (accentColor & 0x00FFFFFF);
        int nameCol = (aText << 24) | 0xF2F5F7;
        int subtleCol = (Math.round(aLine * 0.4f) << 24) | 0xFFFFFF;

        // Sleek tactical dark translucent banner (no clunky Minecraft chat box)
        g.fill(x, y, x + boxW, y + boxH, bgCol);
        g.fill(x, y, x + boxW, y + 1, accentCol);
        g.fill(x, y + boxH - 1, x + boxW, y + boxH, subtleCol);
        // Side accent brackets
        g.fill(x, y, x + 2, y + boxH, accentCol);
        g.fill(x + boxW - 2, y, x + boxW, y + boxH, accentCol);

        // Tier label (small uppercase)
        g.drawString(font, upperTier, (screenWidth - tierW) / 2, y + 6, accentCol, false);

        // Bold/scaled zone title
        g.pose().pushPose();
        g.pose().translate(screenWidth / 2.0f, y + 19, 0);
        g.pose().scale(1.25f, 1.25f, 1.0f);
        g.drawString(font, upperName, -font.width(upperName) / 2, 0, nameCol, true);
        g.pose().popPose();
    }
}
