package dev.zombieworld.client;

import dev.zombieworld.net.ContractActionPacket.Action;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncContractsPacket;
import dev.zombieworld.quests.ContractManager.Difficulty;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ContractScreen extends Screen {
    private static final int PANEL_HEIGHT = 219;
    private static final int VISIBLE_OFFERS = 4;
    private final Screen previous;
    private SyncContractsPacket state;
    private String faction;
    private String selected = "";
    private int first;
    private int refresh;
    private int panelWidth;
    private int x;
    private int y;

    private ContractScreen(SyncContractsPacket packet, Screen previous) {
        super(Component.literal("Контракты фракций"));
        this.state = packet;
        this.faction = packet.selected();
        this.previous = previous;
    }

    public static void receive(SyncContractsPacket packet) {
        Minecraft minecraft = Minecraft.getInstance();
        if (packet.open()) {
            Screen previous = minecraft.screen instanceof ContractScreen current ? current.previous : minecraft.screen;
            minecraft.setScreen(new ContractScreen(packet, previous));
        } else if (minecraft.screen instanceof ContractScreen current) {
            if (!current.state.factions().equals(packet.factions())
                    || !java.util.Objects.equals(current.state.active(), packet.active())) {
                current.state = packet;
                current.rebuildWidgets();
            }
        }
    }

    @Override
    protected void init() {
        panelWidth = Math.min(350, width - 12);
        x = (width - panelWidth) / 2;
        y = Math.max(1, (height - PANEL_HEIGHT) / 2);
        int tabWidth = (panelWidth - 24) / 3;
        int index = 0;
        for (var tab : state.factions()) {
            Button button = button(x + 8 + index++ * (tabWidth + 4), y + 20, tabWidth, tab.name(), () -> {
                faction = tab.id();
                selected = "";
                first = 0;
                rebuildWidgets();
            });
            button.active = !faction.equals(tab.id());
        }
        var tab = tab();
        if (tab == null) {
            return;
        }
        var selectedOffer = tab.offers().stream().filter(row -> row.id().equals(selected)).findFirst().orElse(null);
        first = Math.min(first, Math.max(0, tab.offers().size() - VISIBLE_OFFERS));
        for (int i = first; i < Math.min(first + VISIBLE_OFFERS, tab.offers().size()); i++) {
            var row = tab.offers().get(i);
            String label = (row.id().equals(selected) ? "▶ " : "") + badge(row.difficulty()) + "  "
                    + row.title() + "  $" + row.cash() + " / +" + row.reputation() + " реп";
            var text = Component.literal(font.plainSubstrByWidth(label, panelWidth - 30))
                    .withStyle(style -> style.withColor(color(row.difficulty())));
            addRenderableWidget(Button.builder(text, b -> {
                selected = row.id();
                rebuildWidgets();
            }).bounds(x + 8, y + 63 + (i - first) * 18, panelWidth - 16, 17).build());
        }
        int w = (panelWidth - 24) / 3;
        Button accept = button(x + 8, y + 192, w, "Взять", () -> send(Action.ACCEPT, selected));
        accept.active = state.active() == null && selectedOffer != null && tab.cooldown() == 0 && tab.daily() < tab.limit();
        Button claim = button(x + 12 + w, y + 192, w, "Сдать", () -> send(Action.CLAIM, ""));
        claim.active = state.active() != null && state.active().progress() >= state.active().goal();
        Button cancel = button(x + 16 + w * 2, y + 192, w, "Отменить", () -> send(Action.CANCEL, ""));
        cancel.active = state.active() != null;
    }

    private Button button(int x, int y, int width, String name, Runnable handler) {
        return addRenderableWidget(Button.builder(Component.literal(name), b -> handler.run()).bounds(x, y, width, 18).build());
    }

    private SyncContractsPacket.FactionInfo tab() {
        return state.factions().stream().filter(tab -> tab.id().equals(faction)).findFirst().orElse(null);
    }

    private void send(Action action, String id) {
        ModNetwork.sendContractAction(action, faction, id);
    }

    @Override
    public void tick() {
        if (++refresh >= 40) {
            refresh = 0;
            send(Action.REFRESH, "");
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mx, int my, float partial) {
        renderBackground(graphics);
        graphics.fill(x, y, x + panelWidth, y + PANEL_HEIGHT, 0xF21C251F);
        graphics.drawCenteredString(font, title, x + panelWidth / 2, y + 7, 0xE4F3DF);
        var tab = tab();
        if (tab != null) {
            graphics.drawString(font, "Сегодня " + tab.daily() + "/" + tab.limit() + "   Всего " + tab.total()
                    + "   КД " + tab.cooldown() / 60 + "м " + tab.cooldown() % 60 + "с", x + 9, y + 46, 0xDBDECF, false);
        }
        var active = state.active();
        if (active == null) {
            graphics.drawString(font, "Активных контрактов нет", x + 9, y + 147, 0xAAB9AD, false);
        } else {
            int shade = color(active.difficulty());
            graphics.drawString(font, font.plainSubstrByWidth(active.title(), panelWidth - 18), x + 9, y + 143, shade, false);
            graphics.fill(x + 9, y + 158, x + panelWidth - 9, y + 165, 0xFF36433B);
            int fill = (int) ((panelWidth - 18L) * active.progress() / Math.max(1, active.goal()));
            graphics.fill(x + 9, y + 158, x + 9 + fill, y + 165, 0xFF000000 | shade);
            graphics.drawString(font, active.progress() + "/" + active.goal() + "   $" + active.cash()
                    + " / +" + active.reputation() + " реп", x + 9, y + 173, 0xE4F3DF, false);
        }
        super.render(graphics, mx, my, partial);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        var tab = tab();
        if (tab != null && delta != 0 && mx >= x && mx < x + panelWidth && my >= y + 60 && my < y + 136) {
            int next = Math.max(0, Math.min(tab.offers().size() - VISIBLE_OFFERS, first + (delta > 0 ? -1 : 1)));
            if (next != first) {
                first = next;
                rebuildWidgets();
            }
            return true;
        }
        return super.mouseScrolled(mx, my, delta);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(previous);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String badge(Difficulty difficulty) {
        return switch (difficulty) {
            case EASY -> "Лёгкий";
            case MEDIUM -> "Средний";
            case HARD -> "Сложный";
        };
    }

    private static int color(Difficulty difficulty) {
        return switch (difficulty) {
            case EASY -> 0x8ADB91;
            case MEDIUM -> 0xF5CF73;
            case HARD -> 0xFF8D81;
        };
    }
}
