package dev.zombieworld.client;

import dev.zombieworld.net.AdminActionPacket;
import dev.zombieworld.net.AdminActionPacket.Action;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncAdminPacket;
import dev.zombieworld.net.SyncAdminPacket.AlertRow;
import dev.zombieworld.net.SyncAdminPacket.PlayerRow;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

public final class AdminScreen extends Screen {
    private enum Tab { PLAYERS, INVENTORY, ALERTS, SERVER }

    private static final int BG = 0xFF0E1517;
    private static final int CARD = 0xFF172326;
    private static final int BORDER = 0xFF355054;
    private static final int ACCENT = 0xFF5CE1C6;
    private static final int WARN = 0xFFF5B971;
    private static final int HIGH = 0xFFFF6B6B;
    private static final int TEXT = 0xFFE6EEEE;
    private static final int MUTED = 0xFF9FB0B2;

    private static final int PANEL_W = 468;
    private static final int PANEL_H = 250;

    private SyncAdminPacket state;
    private Tab tab = Tab.PLAYERS;
    private UUID selectedPlayer;
    private int groupIndex;
    private int alertOffset;
    private int left, top;
    private int tickAge;

    private AdminScreen(SyncAdminPacket state) {
        super(Component.literal("Админ-панель"));
        this.state = state;
        if (!state.players().isEmpty()) {
            selectedPlayer = state.players().get(0).id();
        }
    }

    public static void receive(SyncAdminPacket pkt) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof AdminScreen screen) {
            screen.state = pkt;
            if (screen.selectedPlayer == null && !pkt.players().isEmpty()) {
                screen.selectedPlayer = pkt.players().get(0).id();
            }
            screen.rebuildWidgets();
        } else if (pkt.open()) {
            mc.setScreen(new AdminScreen(pkt));
        }
    }

    @Override
    public void tick() {
        tickAge++;
        if (tickAge % 40 == 0) {
            ModNetwork.sendAdminAction(AdminActionPacket.simple(Action.REFRESH));
        }
    }

    @Override
    protected void init() {
        left = (width - PANEL_W) / 2;
        top = Math.max(4, (height - PANEL_H) / 2);

        String[] names = {"ИГРОКИ", "ИНВЕНТАРЬ", "АЛЕРТЫ (" + state.alerts().size() + ")", "СЕРВЕР"};
        Tab[] tabs = Tab.values();
        int tw = (PANEL_W - 24) / 4;
        for (int i = 0; i < tabs.length; i++) {
            final Tab t = tabs[i];
            Button b = addRenderableWidget(new DarkButton(left + 12 + i * tw, top + 28, tw - 4, 18,
                    Component.literal(names[i]), () -> {
                        tab = t;
                        if (t == Tab.INVENTORY && selectedPlayer != null) {
                            ModNetwork.sendAdminAction(new AdminActionPacket(Action.INSPECT_INV, selectedPlayer, ""));
                        }
                        rebuildWidgets();
                    }));
            b.active = tab != t;
        }

        switch (tab) {
            case PLAYERS -> initPlayers();
            case INVENTORY -> initInventory();
            case ALERTS -> initAlerts();
            case SERVER -> initServer();
        }
    }

    private void initPlayers() {
        int y = top + 54;
        int maxRows = Math.min(6, state.players().size());
        for (int i = 0; i < maxRows; i++) {
            PlayerRow r = state.players().get(i);
            final UUID pid = r.id();
            Button pick = addRenderableWidget(new DarkButton(left + 12, y + i * 24, 240, 21,
                    Component.literal((r.alerts() > 0 ? "⚠ " : "") + r.name() + "  $" + r.totalCash() + "  " + r.ping() + "мс"),
                    () -> { selectedPlayer = pid; rebuildWidgets(); }));
            pick.active = !pid.equals(selectedPlayer);
        }

        PlayerRow sel = selectedRow();
        if (sel != null) {
            int ax = left + 266;
            int bw = 92;
            addRenderableWidget(new DarkButton(ax, top + 148, bw, 19, Component.literal("ИНВЕНТАРЬ"), () -> {
                tab = Tab.INVENTORY;
                ModNetwork.sendAdminAction(new AdminActionPacket(Action.INSPECT_INV, sel.id(), ""));
                rebuildWidgets();
            }));
            addRenderableWidget(new DarkButton(ax + bw + 6, top + 148, bw, 19, Component.literal("ТП К НЕМУ"),
                    () -> ModNetwork.sendAdminAction(new AdminActionPacket(Action.TP_TO, sel.id(), ""))));
            addRenderableWidget(new DarkButton(ax, top + 171, bw, 19, Component.literal("КО МНЕ"),
                    () -> ModNetwork.sendAdminAction(new AdminActionPacket(Action.TP_HERE, sel.id(), ""))));
            addRenderableWidget(new DarkButton(ax + bw + 6, top + 171, bw, 19, Component.literal("НАБЛЮДАТЬ"),
                    () -> ModNetwork.sendAdminAction(new AdminActionPacket(Action.TOGGLE_SPEC, sel.id(), ""))));
            addRenderableWidget(new DarkButton(ax, top + 194, bw, 19, Component.literal("ВЫЛЕЧИТЬ"),
                    () -> ModNetwork.sendAdminAction(new AdminActionPacket(Action.HEAL, sel.id(), ""))));
            addRenderableWidget(new DarkButton(ax + bw + 6, top + 194, bw, 19, Component.literal("КИК"),
                    () -> ModNetwork.sendAdminAction(new AdminActionPacket(Action.KICK, sel.id(), ""))));
        }
    }

    private void initInventory() {
        addRenderableWidget(new DarkButton(left + 12, top + 216, 100, 19, Component.literal("ОБНОВИТЬ"), () -> {
            if (selectedPlayer != null) {
                ModNetwork.sendAdminAction(new AdminActionPacket(Action.INSPECT_INV, selectedPlayer, ""));
            }
        }));
        addRenderableWidget(new DarkButton(left + 118, top + 216, 110, 19, Component.literal("СЛЕД. ИГРОК"), () -> {
            if (!state.players().isEmpty()) {
                int idx = 0;
                for (int i = 0; i < state.players().size(); i++) {
                    if (state.players().get(i).id().equals(selectedPlayer)) { idx = (i + 1) % state.players().size(); break; }
                }
                selectedPlayer = state.players().get(idx).id();
                ModNetwork.sendAdminAction(new AdminActionPacket(Action.INSPECT_INV, selectedPlayer, ""));
            }
        }));
    }

    private void initAlerts() {
        addRenderableWidget(new DarkButton(left + 12, top + 218, 128, 19,
                Component.literal(state.muted() ? "УВЕДОМЛ.: ВЫКЛ" : "УВЕДОМЛ.: ВКЛ"),
                () -> ModNetwork.sendAdminAction(AdminActionPacket.simple(Action.TOGGLE_MUTE))));
        addRenderableWidget(new DarkButton(left + 146, top + 218, 96, 19, Component.literal("ОЧИСТИТЬ"),
                () -> ModNetwork.sendAdminAction(AdminActionPacket.simple(Action.CLEAR_ALERTS))));
        addRenderableWidget(new DarkButton(left + PANEL_W - 68, top + 218, 24, 19, Component.literal("▲"),
                () -> alertOffset = Math.max(0, alertOffset - 3)));
        addRenderableWidget(new DarkButton(left + PANEL_W - 38, top + 218, 24, 19, Component.literal("▼"),
                () -> alertOffset = Math.min(Math.max(0, state.alerts().size() - 8), alertOffset + 3)));
    }

    private void initServer() {
        int x = left + 12;
        int w = 104;
        addRenderableWidget(new DarkButton(x, top + 84, w, 20, Component.literal("ДЕНЬ"), () -> simple(Action.TIME_DAY)));
        addRenderableWidget(new DarkButton(x + 110, top + 84, w, 20, Component.literal("НОЧЬ"), () -> simple(Action.TIME_NIGHT)));
        addRenderableWidget(new DarkButton(x + 220, top + 84, w, 20, Component.literal("ЯСНО"), () -> simple(Action.WEATHER_CLEAR)));
        addRenderableWidget(new DarkButton(x + 330, top + 84, w + 8, 20, Component.literal("СОХРАНИТЬ МИР"), () -> simple(Action.SAVE_WORLD)));

        addRenderableWidget(new DarkButton(x, top + 112, w, 20, Component.literal("АИРДРОП C1"), () -> simple(Action.AIRDROP_C1)));
        addRenderableWidget(new DarkButton(x + 110, top + 112, w, 20, Component.literal("АИРДРОП C2"), () -> simple(Action.AIRDROP_C2)));
        addRenderableWidget(new DarkButton(x + 220, top + 112, w, 20, Component.literal("АИРДРОП C3"), () -> simple(Action.AIRDROP_C3)));
        addRenderableWidget(new DarkButton(x + 330, top + 112, w + 8, 20, Component.literal("ВОЛНА ОРДЫ"), () -> simple(Action.HORDE)));

        addRenderableWidget(new DarkButton(x, top + 140, 214, 20, Component.literal("СТОП ВСЕХ ИВЕНТОВ"), () -> simple(Action.STOP_EVENTS)));
        addRenderableWidget(new DarkButton(x + 220, top + 140, 218, 20, Component.literal("РЕЛОАД КОНФИГОВ"), () -> simple(Action.RELOAD_CONFIGS)));

        String gName = currentGroup();
        addRenderableWidget(new DarkButton(x, top + 178, 214, 20,
                Component.literal("ГРУППА: " + (gName.isEmpty() ? "—" : gName)),
                () -> {
                    if (!state.groups().isEmpty()) {
                        groupIndex = (groupIndex + 1) % state.groups().size();
                        rebuildWidgets();
                    }
                }));
        addRenderableWidget(new DarkButton(x + 220, top + 178, 218, 20, Component.literal("ЗОМБИ-ВОЛНА НА ШТАБ"),
                () -> { if (!gName.isEmpty()) ModNetwork.sendAdminAction(new AdminActionPacket(Action.ZOMBIE_WAVE, null, gName)); }));

        addRenderableWidget(new DarkButton(x, top + 206, 140, 20, Component.literal("НАЛЁТ ПСОВ C1"),
                () -> { if (!gName.isEmpty()) ModNetwork.sendAdminAction(new AdminActionPacket(Action.RAID_C1, null, gName)); }));
        addRenderableWidget(new DarkButton(x + 148, top + 206, 140, 20, Component.literal("НАЛЁТ ПСОВ C2"),
                () -> { if (!gName.isEmpty()) ModNetwork.sendAdminAction(new AdminActionPacket(Action.RAID_C2, null, gName)); }));
        addRenderableWidget(new DarkButton(x + 296, top + 206, 142, 20, Component.literal("НАЛЁТ ПСОВ C3"),
                () -> { if (!gName.isEmpty()) ModNetwork.sendAdminAction(new AdminActionPacket(Action.RAID_C3, null, gName)); }));
    }

    private void simple(Action a) {
        ModNetwork.sendAdminAction(AdminActionPacket.simple(a));
    }

    private String currentGroup() {
        if (state.groups().isEmpty()) return "";
        return state.groups().get(Math.floorMod(groupIndex, state.groups().size()));
    }

    private PlayerRow selectedRow() {
        if (selectedPlayer == null) return null;
        return state.players().stream().filter(p -> p.id().equals(selectedPlayer)).findFirst().orElse(null);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        renderBackground(g);
        g.fill(left - 1, top - 1, left + PANEL_W + 1, top + PANEL_H + 1, BORDER);
        g.fill(left, top, left + PANEL_W, top + PANEL_H, BG);
        g.fill(left, top, left + PANEL_W, top + 2, ACCENT);
        g.drawString(font, "АДМИН-ПАНЕЛЬ ZOMBIE WORLD", left + 12, top + 10, TEXT, false);
        String stat = String.format("TPS %.1f · %.1f мс · ОЗУ %d/%d МБ",
                state.tps(), state.mspt(), state.usedMemMb(), state.maxMemMb());
        g.drawString(font, stat, left + PANEL_W - 12 - font.width(stat), top + 10, ACCENT, false);

        super.render(g, mx, my, delta);

        switch (tab) {
            case PLAYERS -> renderPlayers(g);
            case INVENTORY -> renderInventory(g, mx, my);
            case ALERTS -> renderAlerts(g);
            case SERVER -> renderServer(g);
        }
    }

    private void renderPlayers(GuiGraphics g) {
        PlayerRow sel = selectedRow();
        g.fill(left + 260, top + 52, left + PANEL_W - 12, top + 224, CARD);
        if (sel == null) {
            g.drawString(font, "Нет игроков онлайн.", left + 270, top + 64, MUTED, false);
            return;
        }
        int x = left + 268;
        g.drawString(font, sel.name(), x, top + 58, ACCENT, false);
        g.drawString(font, "HP: " + sel.hp() + "/" + sel.maxHp() + "  ·  " + sel.mode(), x, top + 72, TEXT, false);
        g.drawString(font, "Мир: " + sel.dim() + " (" + sel.x() + ", " + sel.y() + ", " + sel.z() + ")", x, top + 85, MUTED, false);
        g.drawString(font, "Всего: $" + sel.totalCash(), x, top + 100, WARN, false);
        g.drawString(font, "Кошелёк: $" + sel.walletCash() + "  |  Нал: $" + sel.looseCash(), x, top + 112, MUTED, false);
        g.drawString(font, "Группа: " + (sel.group().isEmpty() ? "—" : sel.group()), x, top + 125, TEXT, false);
        g.drawString(font, "Ветка: " + sel.skill() + (sel.alerts() > 0 ? "  ·  ⚠" + sel.alerts() : ""),
                x, top + 137, sel.alerts() > 0 ? HIGH : MUTED, false);
    }

    private void renderInventory(GuiGraphics g, int mx, int my) {
        List<ItemStack> items = state.inspectedItems();
        g.drawString(font, "Инвентарь: " + (state.inspectedName().isEmpty() ? "не выбран" : state.inspectedName()),
                left + 12, top + 54, ACCENT, false);
        if (items.size() < 41) {
            g.drawString(font, "Нажми «ОБНОВИТЬ» для снимка инвентаря.", left + 12, top + 80, MUTED, false);
            return;
        }
        ItemStack hovered = ItemStack.EMPTY;
        int gx = left + 12;
        int gy = top + 72;
        // Main inventory (slots 9..35)
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                int slot = 9 + row * 9 + col;
                int sx = gx + col * 20;
                int sy = gy + row * 20;
                ItemStack s = items.get(slot);
                drawSlot(g, sx, sy, s);
                if (mx >= sx && mx < sx + 18 && my >= sy && my < sy + 18) hovered = s;
            }
        }
        // Hotbar (slots 0..8)
        for (int col = 0; col < 9; col++) {
            int sx = gx + col * 20;
            int sy = gy + 68;
            ItemStack s = items.get(col);
            drawSlot(g, sx, sy, s);
            if (mx >= sx && mx < sx + 18 && my >= sy && my < sy + 18) hovered = s;
        }
        // Armor (slots 36..39, reversed for helmet->boots) + Offhand (40)
        int ax = gx + 196;
        g.drawString(font, "Броня", ax, top + 54, MUTED, false);
        for (int i = 0; i < 4; i++) {
            int sx = ax;
            int sy = gy + i * 20;
            ItemStack s = items.get(39 - i);
            drawSlot(g, sx, sy, s);
            if (mx >= sx && mx < sx + 18 && my >= sy && my < sy + 18) hovered = s;
        }
        g.drawString(font, "2-я", ax + 26, top + 54, MUTED, false);
        ItemStack off = items.get(40);
        drawSlot(g, ax + 26, gy, off);
        if (mx >= ax + 26 && mx < ax + 44 && my >= gy && my < gy + 18) hovered = off;

        PlayerRow r = state.players().stream().filter(p -> p.id().equals(state.inspectedId())).findFirst().orElse(null);
        if (r != null) {
            int infoX = ax + 64;
            g.drawString(font, "Баланс: $" + r.totalCash(), infoX, gy + 4, WARN, false);
            g.drawString(font, "Кошелёк: $" + r.walletCash(), infoX, gy + 18, TEXT, false);
            g.drawString(font, "Наличными: $" + r.looseCash(), infoX, gy + 32, TEXT, false);
            g.drawString(font, "HP: " + r.hp() + "/" + r.maxHp(), infoX, gy + 50, MUTED, false);
            g.drawString(font, r.dim() + " " + r.x() + "," + r.y() + "," + r.z(), infoX, gy + 64, MUTED, false);
            g.drawString(font, "Группа: " + (r.group().isEmpty() ? "—" : r.group()), infoX, gy + 78, MUTED, false);
        }
        if (!hovered.isEmpty()) {
            g.renderTooltip(font, hovered, mx, my);
        }
    }

    private void drawSlot(GuiGraphics g, int x, int y, ItemStack stack) {
        g.fill(x, y, x + 18, y + 18, BORDER);
        g.fill(x + 1, y + 1, x + 17, y + 17, CARD);
        if (!stack.isEmpty()) {
            g.renderItem(stack, x + 1, y + 1);
            g.renderItemDecorations(font, stack, x + 1, y + 1);
        }
    }

    private void renderAlerts(GuiGraphics g) {
        List<AlertRow> list = state.alerts();
        g.fill(left + 12, top + 52, left + PANEL_W - 12, top + 210, CARD);
        if (list.isEmpty()) {
            g.drawString(font, "Подозрительной активности нет.", left + 22, top + 64, ACCENT, false);
            return;
        }
        int end = Math.min(list.size(), alertOffset + 9);
        int y = top + 58;
        for (int i = alertOffset; i < end; i++) {
            AlertRow a = list.get(i);
            int col = a.high() ? HIGH : WARN;
            String line = "[" + a.time() + "] " + a.player() + " — " + a.reason();
            g.drawString(font, font.plainSubstrByWidth(line, PANEL_W - 36), left + 18, y, col, false);
            y += 16;
        }
    }

    private void renderServer(GuiGraphics g) {
        g.drawString(font, "Онлайн: " + state.players().size()
                + "   ·   Активных ивентов: " + state.activeEvents()
                + "   ·   Группировок: " + state.groupCount(),
                left + 12, top + 58, TEXT, false);
        g.drawString(font, "Время, погода и события:", left + 12, top + 71, MUTED, false);
        g.drawString(font, "Рейды и волны на группировку:", left + 12, top + 165, MUTED, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static final class DarkButton extends Button {
        DarkButton(int x, int y, int w, int h, Component label, Runnable press) {
            super(x, y, w, h, label, ignored -> press.run(), DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float delta) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            g.fill(x, y, x + w, y + h, active && isHoveredOrFocused() ? ACCENT : BORDER);
            g.fill(x + 1, y + 1, x + w - 1, y + h - 1, !active ? BG : isHoveredOrFocused() ? 0xFF23373B : CARD);
            String txt = Minecraft.getInstance().font.plainSubstrByWidth(getMessage().getString(), w - 6);
            int color = active ? TEXT : MUTED;
            g.drawString(Minecraft.getInstance().font, txt,
                    x + (w - Minecraft.getInstance().font.width(txt)) / 2, y + (h - 8) / 2, color, false);
        }
    }
}
