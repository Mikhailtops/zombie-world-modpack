package dev.zombieworld.client;

import dev.zombieworld.factions.TrustTier;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.ShopActionPacket;
import dev.zombieworld.net.SyncShopStatePacket;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

public final class ShopScreen extends Screen {
    private static final int WIDTH = 420, HEIGHT = 270;
    private static final int SX = 22, SY = 24, SW = 376, SH = 222;
    private static final int ROWS = 5, ROW_TOP = 85, ROW_HEIGHT = 27;
    private static final int TEXT = 0xFFE5EAE7, MUTED = 0xFFA1ACA6, BAD = 0xFFFF8280;
    private static final int PANEL = 0xFF181D1C, ROW = 0xFF222A27, HOVER = 0xFF303C35;

    private record Hit(int x, int y, int w, int h, Runnable action) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final List<Hit> hits = new ArrayList<>();
    private SyncShopStatePacket state;
    private boolean selling;
    private boolean awaiting;
    private int quantity = 1;
    private int first;
    private float scale = 1.0f;
    private int left, top;
    private String notice = "";
    private boolean success;

    ShopScreen(SyncShopStatePacket initial) {
        super(Component.literal(initial.title()));
        state = initial;
    }

    boolean hasSession(UUID id) {
        return state.session().equals(id);
    }

    void update(SyncShopStatePacket update) {
        state = update;
        scroll(0);
        if (!update.message().isEmpty()) {
            awaiting = false;
            notice = update.message();
            success = update.success();
        }
    }

    private List<SyncShopStatePacket.Offer> offers() {
        return selling ? state.sell() : state.buy();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        hits.clear();
        scale = Math.max(0.05f, Math.min(1, Math.min((width - 12f) / WIDTH, (height - 12f) / HEIGHT)));
        left = (width - Math.round(WIDTH * scale)) / 2;
        top = (height - Math.round(HEIGHT * scale)) / 2;
        double mx = (mouseX - left) / scale;
        double my = (mouseY - top) / scale;
        graphics.pose().pushPose();
        graphics.pose().translate(left, top, 0);
        graphics.pose().scale(scale, scale, 1);
        String theme = switch (state.theme()) {
            case "kordon" -> "kordon";
            case "sterv" -> "sterv";
            default -> "oplot";
        };
        graphics.blit(ResourceLocation.fromNamespaceAndPath("zombieworld", "textures/gui/shop_" + theme + ".png"),
                0, 0, 0, 0, WIDTH, HEIGHT, WIDTH, HEIGHT);
        graphics.enableScissor(left + (int) Math.ceil(SX * scale), top + (int) Math.ceil(SY * scale),
                left + (int) Math.floor((SX + SW) * scale), top + (int) Math.floor((SY + SH) * scale));
        graphics.fill(SX, SY, SX + SW, SY + SH, PANEL);
        int accent = state.accent();
        graphics.fill(SX + 6, 55, SX + SW - 6, 56, accent);
        String balance = "$" + state.balance();
        int balanceX = 367 - font.width(balance);
        text(graphics, state.title(), 30, 31, balanceX - 38, accent);
        text(graphics, state.subtitle(), 30, 44, 230, MUTED);
        graphics.drawString(font, balance, balanceX, 31, accent, false);
        button(graphics, 374, 29, 16, 15, "×", false, true, mx, my, this::onClose);
        String reputation = state.trust().displayName() + " " + state.reputation();
        graphics.drawString(font, reputation, 389 - font.width(reputation), 44,
                state.trust() == TrustTier.HOSTILE ? BAD : TEXT, false);
        button(graphics, 30, 62, 71, 17, "КУПИТЬ", !selling, true, mx, my, () -> changeTab(false));
        button(graphics, 104, 62, 79, 17, "ПРОДАТЬ", selling, true, mx, my, () -> changeTab(true));
        int x = 276;
        for (int lots : new int[]{1, 5, 10}) {
            button(graphics, x, 62, 36, 17, "×" + lots, quantity == lots, true, mx, my, () -> quantity = lots);
            x += 38;
        }
        renderOffers(graphics, mx, my);
        graphics.fill(30, 225, 390, 226, 0xFF3C4941);
        String footer = state.trust() == TrustTier.HOSTILE ? "Враждебная фракция"
                : awaiting ? "Обработка сделки…" : notice;
        text(graphics, footer, 30, 232, 358, success && !awaiting ? accent : BAD);
        graphics.disableScissor();
        graphics.pose().popPose();
    }

    private void renderOffers(GuiGraphics graphics, double mx, double my) {
        var offers = offers();
        if (offers.isEmpty()) {
            text(graphics, "Нет предложений", 30, 96, 330, MUTED);
            return;
        }
        for (int index = first; index < Math.min(first + ROWS, offers.size()); index++) {
            var offer = offers.get(index);
            int y = ROW_TOP + (index - first) * ROW_HEIGHT;
            boolean affordable = selling || state.balance() >= (long) offer.price() * quantity;
            boolean enabled = offer.allowed() && affordable && !awaiting;
            boolean hover = mx >= 30 && mx < 371 && my >= y && my < y + 25;
            graphics.fill(30, y, 371, y + 25, hover && enabled ? HOVER : ROW);
            graphics.fill(30, y, 32, y + 25, offer.allowed() ? state.accent() : 0xFF606662);
            graphics.renderItem(offer.icon(), 36, y + 4);
            text(graphics, offer.label(), 58, y + 3, 198, offer.allowed() ? TEXT : MUTED);
            text(graphics, "×" + (offer.count() * quantity), 58, y + 14, 60, MUTED);
            String price = "$" + (long) offer.price() * quantity;
            int priceColor = !offer.allowed() ? MUTED : affordable ? state.accent() : BAD;
            graphics.drawString(font, price, 363 - font.width(price), y + 3, priceColor, false);
            if (offer.basePrice() != offer.price()) {
                String old = "$" + (long) offer.basePrice() * quantity;
                graphics.drawString(font, Component.literal(old).withStyle(ChatFormatting.STRIKETHROUGH),
                        363 - font.width(old), y + 14, MUTED, false);
            }
            if (!offer.allowed()) {
                drawLock(graphics, 223, y + 13);
                String requirement = offer.contractsMet() ? "Доверие " + offer.minTrust() : "Контракты " + offer.minContracts();
                text(graphics, requirement, 234, y + 14, 82, MUTED);
            }
            if (enabled) {
                hits.add(new Hit(30, y, 341, 25, () -> trade(offer)));
            }
        }
        if (offers.size() > ROWS) {
            button(graphics, 375, ROW_TOP, 15, 14, "▲", false, first > 0, mx, my, () -> scroll(-1));
            button(graphics, 375, 204, 15, 14, "▼", false, first + ROWS < offers.size(), mx, my, () -> scroll(1));
            graphics.fill(381, 102, 384, 201, 0xFF394640);
            int height = Math.max(8, 99 * ROWS / offers.size());
            int offset = (99 - height) * first / (offers.size() - ROWS);
            graphics.fill(381, 102 + offset, 384, 102 + offset + height, state.accent());
        }
    }

    private void trade(SyncShopStatePacket.Offer offer) {
        if (!awaiting) {
            awaiting = true;
            ModNetwork.sendShopAction(new ShopActionPacket(state.session(), state.revision(),
                    selling ? ShopActionPacket.Action.SELL : ShopActionPacket.Action.BUY, offer.id(), quantity));
        }
    }

    private void button(GuiGraphics graphics, int x, int y, int w, int h, String text, boolean active,
                        boolean enabled, double mx, double my, Runnable action) {
        var hit = new Hit(x, y, w, h, action);
        graphics.fill(x, y, x + w, y + h, active || enabled && hit.contains(mx, my) ? HOVER : ROW);
        if (active) {
            graphics.fill(x, y + h - 1, x + w, y + h, state.accent());
        }
        graphics.drawString(font, text, x + (w - font.width(text)) / 2, y + (h - 8) / 2,
                active ? state.accent() : enabled ? TEXT : MUTED, false);
        if (enabled) {
            hits.add(hit);
        }
    }

    private static void drawLock(GuiGraphics graphics, int x, int y) {
        graphics.fill(x + 1, y, x + 6, y + 1, MUTED);
        graphics.fill(x + 1, y + 1, x + 2, y + 4, MUTED);
        graphics.fill(x + 5, y + 1, x + 6, y + 4, MUTED);
        graphics.fill(x, y + 4, x + 7, y + 9, MUTED);
    }

    private void text(GuiGraphics graphics, String value, int x, int y, int maxWidth, int color) {
        graphics.drawString(font, font.plainSubstrByWidth(value, Math.max(0, maxWidth)), x, y, color, false);
    }

    private void changeTab(boolean next) {
        if (selling != next && !awaiting) {
            selling = next;
            first = 0;
            notice = "";
        }
    }

    private void scroll(int delta) {
        first = Math.max(0, Math.min(first + delta, Math.max(0, offers().size() - ROWS)));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            double x = (mouseX - left) / scale;
            double y = (mouseY - top) / scale;
            for (Hit hit : hits) {
                if (hit.contains(x, y)) {
                    hit.action.run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        double x = (mouseX - left) / scale;
        double y = (mouseY - top) / scale;
        if (x >= SX && x < SX + SW && y >= ROW_TOP && y < 221 && delta != 0) {
            scroll(delta < 0 ? 1 : -1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        switch (key) {
            case GLFW.GLFW_KEY_UP -> scroll(-1);
            case GLFW.GLFW_KEY_DOWN -> scroll(1);
            case GLFW.GLFW_KEY_PAGE_UP -> scroll(-ROWS);
            case GLFW.GLFW_KEY_PAGE_DOWN -> scroll(ROWS);
            default -> { return super.keyPressed(key, scanCode, modifiers); }
        }
        return true;
    }

    @Override
    public void removed() {
        if (minecraft != null && minecraft.getConnection() != null) {
            ModNetwork.sendShopAction(new ShopActionPacket(state.session(), state.revision(),
                    ShopActionPacket.Action.CLOSE, "", 0));
        }
        super.removed();
    }
}
