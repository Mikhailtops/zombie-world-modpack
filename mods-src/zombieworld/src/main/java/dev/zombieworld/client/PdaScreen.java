package dev.zombieworld.client;

import dev.zombieworld.net.ContractActionPacket;
import dev.zombieworld.net.GroupActionPacket;
import dev.zombieworld.net.SkillActionPacket;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncPdaStatePacket;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;

public final class PdaScreen extends Screen {
    private static final ResourceLocation FRAME_TEX =
            ResourceLocation.fromNamespaceAndPath("zombieworld", "textures/gui/pda_frame.png");
    private static final int FW = 420;
    private static final int FH = 270;
    // Exact inner screen rectangle generated into pda_frame.png
    private static final int SX = 42;
    private static final int SY = 28;
    private static final int SW = 314;
    private static final int SH = 214;

    // Green phosphor palette (Theme B)
    private static final int C_BG = 0xFF0E150D;
    private static final int C_HEADER = 0xFF0B100A;
    private static final int C_PANEL = 0xFF141C13;
    private static final int C_CARD = 0xFF182317;
    private static final int C_TAB_ON = 0xFF1F3A22;
    private static final int C_BORDER = 0xFF2E452B;
    private static final int C_ACCENT = 0xFF6CE07F;
    private static final int C_ACCENT_SOFT = 0xFF1C351E;
    private static final int C_TEXT = 0xFFC6F2CC;
    private static final int C_MUTED = 0xFF638C68;
    private static final int C_BAD = 0xFFE06C53;
    private static final int C_SCAN = 0x1E000000;

    private record HitRect(int x, int y, int w, int h, Runnable action) {
        boolean inside(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private SyncPdaStatePacket state;
    private int activeTab = 0; // 0 = summary, 1 = factions, 2 = market
    private int marketQty = 1;
    private static final int[] QTY_STEPS = {1, 2, 3, 5, 10};
    private int qtyStepIdx = 0;
    private int marketScroll;
    private int marketRows;
    private int refreshTicks;
    private final List<HitRect> hits = new ArrayList<>();
    private int frameLeft;
    private int frameTop;

    public PdaScreen(SyncPdaStatePacket initial) {
        super(Component.literal("Полевой КПК"));
        this.state = initial;
    }

    public void updateState(SyncPdaStatePacket next) {
        this.state = next;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        if (++refreshTicks >= 40) {
            refreshTicks = 0;
            ModNetwork.sendPdaRefresh();
        }
    }

    private void clickSound(float pitch) {
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, pitch));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        hits.clear();

        // Scale down gracefully if window is smaller than 420x270 GUI pixels
        float scale = Math.min(1.0f, Math.min((this.width - 12f) / FW, (this.height - 12f) / FH));
        int drawW = Math.round(FW * scale);
        int drawH = Math.round(FH * scale);
        frameLeft = (this.width - drawW) / 2;
        frameTop = (this.height - drawH) / 2;

        g.pose().pushPose();
        g.pose().translate(frameLeft, frameTop, 0);
        g.pose().scale(scale, scale, 1.0f);

        double localMx = (mouseX - frameLeft) / scale;
        double localMy = (mouseY - frameTop) / scale;

        // 1) Draw weathered brushed-metal frame
        g.blit(FRAME_TEX, 0, 0, 0, 0, FW, FH, FW, FH);

        // 2) Live LED glow on left edge of physical frame (exact inside cutout, no bleed)
        long ms = System.currentTimeMillis();
        if (state.online) {
            g.fill(13, 47, 21, 53, 0xFF5CFF73);
        } else if ((ms / 500L) % 2L == 0L) {
            g.fill(13, 36, 21, 42, 0xFFFF4A4A);
        }

        // Physical right-side button hitboxes (top red = close, bottom green = refresh, D-pad up/down = tabs)
        hits.add(new HitRect(370, 70, 26, 22, () -> {
            clickSound(0.85f);
            this.onClose();
        }));
        hits.add(new HitRect(370, 100, 26, 22, () -> {
            activeTab = (activeTab + 2) % 3;
            clickSound(1.1f);
        }));
        hits.add(new HitRect(370, 148, 26, 22, () -> {
            activeTab = (activeTab + 1) % 3;
            clickSound(1.1f);
        }));
        hits.add(new HitRect(370, 178, 26, 22, () -> {
            ModNetwork.sendPdaRefresh();
            clickSound(1.3f);
        }));

        // 3) Inner screen backdrop
        g.fill(SX, SY, SX + SW, SY + SH, C_BG);

        // Header bar
        int hdrH = 22;
        g.fill(SX, SY, SX + SW, SY + hdrH, C_HEADER);
        g.fill(SX, SY + hdrH, SX + SW, SY + hdrH + 1, C_BORDER);

        String sigText = switch (state.signal) {
            case BASE -> "● База";
            case TOWER -> "● Вышка";
            case NONE -> "○ Нет сигнала";
        };
        int sigCol = state.online ? C_ACCENT : C_BAD;
        g.drawString(font, sigText, SX + 6, SY + 7, sigCol, false);
        g.drawString(font, "104.2 FM", SX + 148, SY + 7, C_MUTED, false);

        String balText = "$" + state.balance;
        int balW = Math.max(44, font.width(balText) + 10);
        int balX = SX + SW - balW - 22;
        g.fill(balX, SY + 4, balX + balW, SY + 18, C_ACCENT_SOFT);
        drawBorder(g, balX, SY + 4, balW, 14, C_ACCENT);
        g.drawString(font, balText, balX + 5, SY + 7, C_ACCENT, false);

        // Close button inside top-right
        int xBtn = SX + SW - 18;
        g.fill(xBtn, SY + 4, xBtn + 14, SY + 18, C_CARD);
        drawBorder(g, xBtn, SY + 4, 14, 14, C_BORDER);
        g.drawString(font, "×", xBtn + 4, SY + 7, C_TEXT, false);
        hits.add(new HitRect(xBtn, SY + 4, 14, 14, () -> {
            clickSound(0.85f);
            this.onClose();
        }));

        // Left tab sidebar
        int tabW = 68;
        int bodyY = SY + hdrH + 1;
        int bodyH = SH - hdrH - 1;
        g.fill(SX, bodyY, SX + tabW, bodyY + bodyH, C_PANEL);
        g.fill(SX + tabW, bodyY, SX + tabW + 1, bodyY + bodyH, C_BORDER);

        String[] tabs = {"СВОДКА", "ФРАКЦИИ", "РЫНОК"};
        for (int i = 0; i < tabs.length; i++) {
            int ty = bodyY + 8 + i * 28;
            boolean on = (i == activeTab);
            boolean hov = localMx >= SX + 4 && localMx <= SX + tabW - 4 && localMy >= ty && localMy <= ty + 22;
            g.fill(SX + 4, ty, SX + tabW - 4, ty + 22, on ? C_TAB_ON : (hov ? 0xFF1D291C : C_CARD));
            if (on) {
                g.fill(SX + 4, ty, SX + 6, ty + 22, C_ACCENT);
            } else {
                drawBorder(g, SX + 4, ty, tabW - 8, 22, C_BORDER);
            }
            g.drawString(font, tabs[i], SX + 10, ty + 7, on ? C_ACCENT : C_MUTED, false);
            int idx = i;
            hits.add(new HitRect(SX + 4, ty, tabW - 8, 22, () -> {
                activeTab = idx;
                ModNetwork.sendPdaRefresh();
                clickSound(1.15f);
            }));
        }

        int contractsY = bodyY + 89;
        g.fill(SX + 4, contractsY, SX + tabW - 4, contractsY + 22, C_CARD);
        drawBorder(g, SX + 4, contractsY, tabW - 8, 22, C_BORDER);
        g.drawString(font, "КОНТРАКТЫ", SX + 8, contractsY + 7, C_ACCENT, false);
        hits.add(new HitRect(SX + 4, contractsY, tabW - 8, 22, () ->
                ModNetwork.sendContractAction(ContractActionPacket.Action.OPEN, "", "")));

        int skillsY = contractsY + 24;
        g.fill(SX + 4, skillsY, SX + tabW - 4, skillsY + 22, C_CARD);
        drawBorder(g, SX + 4, skillsY, tabW - 8, 22, C_BORDER);
        g.drawString(font, Component.translatable("skill.zombieworld.pda_button"), SX + 8, skillsY + 7, C_ACCENT, false);
        hits.add(new HitRect(SX + 4, skillsY, tabW - 8, 22, () ->
                SkillsScreen.send(SkillActionPacket.Action.REFRESH, SkillBranch.NONE, true)));

        int groupsY = skillsY + 24;
        g.fill(SX + 4, groupsY, SX + tabW - 4, groupsY + 21, C_CARD);
        drawBorder(g, SX + 4, groupsY, tabW - 8, 21, C_BORDER);
        g.drawString(font, Component.translatable("group.zombieworld.pda"), SX + 8, groupsY + 7, C_ACCENT, false);
        hits.add(new HitRect(SX + 4, groupsY, tabW - 8, 21, () ->
                ModNetwork.sendGroupAction(GroupActionPacket.simple(GroupActionPacket.Action.OPEN))));

        // Zone badge at bottom of sidebar
        int zy = bodyY + bodyH - 31;
        g.fill(SX + 4, zy, SX + tabW - 4, zy + 28, C_CARD);
        drawBorder(g, SX + 4, zy, tabW - 8, 28, C_BORDER);
        g.drawString(font, state.zoneTierId.toUpperCase(), SX + 8, zy + 5, state.online ? C_ACCENT : C_TEXT, false);
        g.drawString(font, "-" + state.discountPct + "%", SX + 8, zy + 16, C_MUTED, false);

        // Main content area
        int cx = SX + tabW + 7;
        int cy = bodyY + 6;
        int cw = SW - tabW - 14;
        int ch = bodyH - 12;

        switch (activeTab) {
            case 0 -> renderSummary(g, cx, cy, cw, ch, localMx, localMy);
            case 1 -> renderFactions(g, cx, cy, cw);
            case 2 -> renderMarket(g, cx, cy, cw, ch, localMx, localMy, ms);
        }

        // Subtle CRT scanlines across screen only
        for (int ly = SY; ly < SY + SH; ly += 3) {
            g.fill(SX, ly, SX + SW, ly + 1, C_SCAN);
        }

        g.pose().popPose();
    }

    private void renderSummary(GuiGraphics g, int cx, int cy, int cw, int ch, double mx, double my) {
        g.drawString(font, "АКТИВНЫЕ СОБЫТИЯ (" + state.events.size() + ")", cx, cy, C_MUTED, false);
        int y = cy + 12;
        if (state.events.isEmpty()) {
            g.fill(cx, y, cx + cw, y + 22, C_CARD);
            drawBorder(g, cx, y, cw, 22, C_BORDER);
            g.drawString(font, "В эфире тихо — событий нет", cx + 6, y + 7, C_MUTED, false);
            y += 28;
        } else {
            int maxEv = Math.min(3, state.events.size());
            for (int i = 0; i < maxEv; i++) {
                var e = state.events.get(i);
                int accent = EventColors.accent(e.eventClass(), e.state());
                g.fill(cx, y, cx + cw, y + 26, C_CARD);
                g.fill(cx, y, cx + 2, y + 26, accent);
                drawBorder(g, cx, y, cw, 26, C_BORDER);
                g.drawString(font, EventColors.fitLabel(font, e.label(), cw - 56), cx + 6, y + 4, accent, false);
                String meta = e.status() + (e.secondsLeft() > 0 ? " · " + formatSec(e.secondsLeft()) : "");
                g.drawString(font, meta, cx + 6, y + 15, C_MUTED, false);

                Minecraft mc = Minecraft.getInstance();
                String distTxt = "AUTO";
                if (mc.player != null) {
                    int dist = (int) Math.round(Math.sqrt(
                            mc.player.distanceToSqr(e.x() + 0.5, e.y(), e.z() + 0.5)));
                    distTxt = dist + " м";
                }
                int bx = cx + cw - 46;
                g.fill(bx, y + 6, bx + 42, y + 20, C_ACCENT_SOFT);
                drawBorder(g, bx, y + 6, 42, 14, accent);
                g.drawString(font, distTxt, bx + (42 - font.width(distTxt)) / 2, y + 9, accent, false);
                y += 30;
            }
        }

        // Radio archive
        g.drawString(font, "АРХИВ РАДИО 104.2 FM", cx, y + 2, C_MUTED, false);
        y += 13;
        int logH = Math.max(28, (cy + ch) - y);
        g.fill(cx, y, cx + cw, y + logH, C_PANEL);
        drawBorder(g, cx, y, cw, logH, C_BORDER);
        if (state.radioLog.isEmpty()) {
            g.drawString(font, "Архив пока пуст.", cx + 6, y + 6, C_MUTED, false);
        } else {
            int maxLines = Math.max(1, (logH - 8) / 10);
            for (int i = 0; i < Math.min(maxLines, state.radioLog.size()); i++) {
                String line = state.radioLog.get(i);
                var kind = EventColors.fromRadio(line);
                int col = kind == null ? (i == 0 ? C_TEXT : C_MUTED)
                        : EventColors.accent(kind, dev.zombieworld.net.SyncEventZonesPacket.STATE_UNLOCKED);
                g.drawString(font, font.plainSubstrByWidth(line, cw - 10), cx + 5, y + 5 + i * 10, col, false);
            }
        }
    }

    private void renderFactions(GuiGraphics g, int cx, int cy, int cw) {
        g.drawString(font, "ДОСЬЕ ФРАКЦИЙ", cx, cy, C_MUTED, false);
        int y = cy + 14;
        for (var f : state.factions) {
            g.fill(cx, y, cx + cw, y + 36, C_CARD);
            drawBorder(g, cx, y, cw, 36, C_BORDER);
            boolean hostile = f.score() < 0;
            g.drawString(font, f.name(), cx + 7, y + 5, C_TEXT, false);
            String right = f.tier() + " (" + f.score() + ")";
            g.drawString(font, right, cx + cw - font.width(right) - 7, y + 5, hostile ? C_BAD : C_ACCENT, false);

            // Progress bar -100..+100
            int barX = cx + 7;
            int barY = y + 20;
            int barW = cw - 14;
            g.fill(barX, barY, barX + barW, barY + 8, C_HEADER);
            int mid = barX + barW / 2;
            int fillW = (int) Math.round(Math.abs(f.score()) / 100.0 * (barW / 2.0));
            if (f.score() >= 0) {
                g.fill(mid, barY + 1, mid + fillW, barY + 7, C_ACCENT);
            } else {
                g.fill(mid - fillW, barY + 1, mid, barY + 7, C_BAD);
            }
            g.fill(mid, barY, mid + 1, barY + 8, C_TEXT);
            y += 41;
        }
    }

    private void renderMarket(GuiGraphics g, int cx, int cy, int cw, int ch, double mx, double my, long ms) {
        if (!state.online) {
            g.fill(cx, cy, cx + cw, cy + ch, C_HEADER);
            drawBorder(g, cx, cy, cw, ch, C_BAD);
            // Animated subtle static noise stripes
            for (int i = 0; i < 14; i++) {
                int sy = cy + 6 + (int) (((ms / 40L) + i * 19L) % Math.max(1, ch - 12));
                g.fill(cx + 4, sy, cx + cw - 4, sy + 2, 0x226CE07F);
            }
            String t1 = "○ НЕТ РАДИОСИГНАЛА";
            String t2 = "Найдите базу";
            String t3 = "или радиовышку.";
            g.drawString(font, t1, cx + (cw - font.width(t1)) / 2, cy + ch / 2 - 18, C_BAD, false);
            g.drawString(font, t2, cx + (cw - font.width(t2)) / 2, cy + ch / 2, C_MUTED, false);
            g.drawString(font, t3, cx + (cw - font.width(t3)) / 2, cy + ch / 2 + 12, C_MUTED, false);
            return;
        }

        g.drawString(font, "ЧЁРНЫЙ РЫНОК", cx, cy + 2, C_MUTED, false);
        // Quantity selector (-  xN  +) in top-right of market tab
        int qx = cx + cw - 62;
        g.fill(qx, cy - 1, qx + 14, cy + 11, C_ACCENT_SOFT);
        drawBorder(g, qx, cy - 1, 14, 12, C_ACCENT);
        g.drawString(font, "-", qx + 5, cy + 1, C_ACCENT, false);
        hits.add(new HitRect(qx, cy - 1, 14, 12, () -> {
            qtyStepIdx = Math.max(0, qtyStepIdx - 1);
            marketQty = QTY_STEPS[qtyStepIdx];
            clickSound(0.95f);
        }));

        String qLabel = "×" + marketQty;
        g.fill(qx + 16, cy - 1, qx + 44, cy + 11, C_CARD);
        drawBorder(g, qx + 16, cy - 1, 28, 12, C_BORDER);
        g.drawString(font, qLabel, qx + 16 + (28 - font.width(qLabel)) / 2, cy + 1, C_TEXT, false);

        g.fill(qx + 46, cy - 1, qx + 60, cy + 11, C_ACCENT_SOFT);
        drawBorder(g, qx + 46, cy - 1, 14, 12, C_ACCENT);
        g.drawString(font, "+", qx + 51, cy + 1, C_ACCENT, false);
        hits.add(new HitRect(qx + 46, cy - 1, 14, 12, () -> {
            qtyStepIdx = Math.min(QTY_STEPS.length - 1, qtyStepIdx + 1);
            marketQty = QTY_STEPS[qtyStepIdx];
            clickSound(1.2f);
        }));

        int y = cy + 13;
        marketRows = Math.max(0, (ch - 12) / 20);
        marketScroll = Math.min(marketScroll, Math.max(0, state.offers.size() - marketRows));
        for (int i = marketScroll; i < state.offers.size(); i++) {
            var o = state.offers.get(i);
            if (y + 19 > cy + ch) {
                break;
            }
            long totalPrice = (long) o.price() * marketQty;
            boolean canAfford = o.allowed() && state.balance >= totalPrice;
            String price = "$" + totalPrice;
            int bx = cx + cw - 46;
            int priceX = bx - 6 - font.width(price);
            int textWidth = Math.max(0, priceX - cx - 10);
            g.fill(cx, y, cx + cw, y + 18, C_CARD);
            drawBorder(g, cx, y, cw, 18, C_BORDER);
            g.drawString(font, font.plainSubstrByWidth(o.title(), textWidth), cx + 5, y + 1,
                    canAfford ? C_TEXT : C_MUTED, false);
            String detail = o.category() + (o.trend().isEmpty() ? "" : " " + o.trend());
            g.drawString(font, font.plainSubstrByWidth(detail, textWidth), cx + 5, y + 9, C_MUTED, false);
            g.drawString(font, price, priceX, y + 5, canAfford ? C_ACCENT : C_BAD, false);

            boolean hov = canAfford && mx >= bx && mx <= bx + 42 && my >= y + 2 && my <= y + 16;
            g.fill(bx, y + 2, bx + 42, y + 16, canAfford ? (hov ? C_TAB_ON : C_ACCENT_SOFT) : C_HEADER);
            drawBorder(g, bx, y + 2, 42, 14, canAfford ? C_ACCENT : C_BORDER);
            g.drawString(font, o.allowed() ? "КУПИТЬ" : "ЗАКРЫТ", bx + 4, y + 5, canAfford ? C_ACCENT : C_MUTED, false);
            if (canAfford) {
                int qty = marketQty;
                hits.add(new HitRect(bx, y + 2, 42, 14, () -> {
                    ModNetwork.sendPdaOrder(o.id(), qty, o.price());
                    clickSound(1.25f);
                }));
            }
            y += 20;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (activeTab == 2 && state.online && delta != 0) {
            int limit = Math.max(0, state.offers.size() - marketRows);
            marketScroll = Math.min(limit, Math.max(0, marketScroll + (delta > 0 ? -1 : 1)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            float scale = Math.min(1.0f, Math.min((this.width - 12f) / FW, (this.height - 12f) / FH));
            double lx = (mouseX - frameLeft) / scale;
            double ly = (mouseY - frameTop) / scale;
            for (HitRect h : hits) {
                if (h.inside(lx, ly)) {
                    h.action().run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private static void drawBorder(GuiGraphics g, int x, int y, int w, int h, int col) {
        g.fill(x, y, x + w, y + 1, col);
        g.fill(x, y + h - 1, x + w, y + h, col);
        g.fill(x, y, x + 1, y + h, col);
        g.fill(x + w - 1, y, x + w, y + h, col);
    }

    private static String formatSec(int total) {
        int m = total / 60;
        int s = total % 60;
        return m > 0 ? String.format("%d:%02d", m, s) : (s + "с");
    }

    private static String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : (text.substring(0, max - 1) + "…");
    }
}
