package dev.zombieworld.client;

import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SkillActionPacket;
import dev.zombieworld.net.SkillActionPacket.Action;
import dev.zombieworld.net.SyncSkillsPacket;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.SkillsData.Cooldown;
import java.util.StringJoiner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class SkillsScreen extends Screen {
    private static final int PANEL_HEIGHT = 232;
    private static final SkillBranch[] BRANCHES = {SkillBranch.ASSAULT, SkillBranch.SCOUT, SkillBranch.MEDIC, SkillBranch.ENGINEER};
    private final Screen previous;
    private SyncSkillsPacket state;
    private int refreshTicks;
    private int panelWidth;
    private int x;
    private int y;

    private SkillsScreen(SyncSkillsPacket state, Screen previous) {
        super(Component.translatable("skill.zombieworld.title"));
        this.state = state;
        this.previous = previous;
    }

    public static void receive(SyncSkillsPacket packet) {
        Minecraft client = Minecraft.getInstance();
        if (client.screen instanceof SkillsScreen current) {
            if (!current.state.equals(packet)) {
                current.state = packet;
                current.rebuildWidgets();
            }
        } else if (packet.open()) {
            client.setScreen(new SkillsScreen(packet, client.screen));
        }
    }

    @Override
    protected void init() {
        panelWidth = Math.min(360, width - 12);
        x = (width - panelWidth) / 2;
        y = Math.max(0, (height - PANEL_HEIGHT) / 2);
        int cardWidth = (panelWidth - 26) / 2;
        for (int i = 0; i < BRANCHES.length; i++) {
            SkillBranch branch = BRANCHES[i];
            boolean active = state.branch() == branch;
            var label = Component.translatable(active ? "skill.zombieworld.active" : "skill.zombieworld.select");
            Button button = Button.builder(label, pressed -> confirm(branch))
                    .bounds(x + 13 + i % 2 * (cardWidth + 8), y + 62 + i / 2 * 59, cardWidth - 8, 15)
                    .tooltip(Tooltip.create(Component.translatable(branch.translationKey() + ".perks"))).build();
            button.active = state.branch() == SkillBranch.NONE;
            addRenderableWidget(button);
        }

        Button reset = Button.builder(Component.translatable("skill.zombieworld.free_reset"), pressed ->
                minecraft.setScreen(new ConfirmScreen(answer -> {
                    minecraft.setScreen(this);
                    if (answer) {
                        send(Action.RESET, SkillBranch.NONE, false);
                    }
                }, Component.translatable("skill.zombieworld.free_reset"),
                        Component.translatable("skill.zombieworld.confirm_reset"))))
                .bounds(x + 9, y + 207, cardWidth - 4, 17)
                .tooltip(Tooltip.create(Component.translatable("skill.zombieworld.reset_hint"))).build();
        reset.active = state.freeReset();
        addRenderableWidget(reset);

        if (state.branch() == SkillBranch.SCOUT) {
            Button mark = Button.builder(Component.translatable("skill.zombieworld.mark_label"), pressed -> {
                onClose();
                send(Action.MARK_TARGET, SkillBranch.NONE, false);
            }).bounds(x + panelWidth - cardWidth - 5, y + 207, cardWidth - 4, 17).build();
            mark.active = state.level() >= 4 && state.cooldowns().get(Cooldown.MARK.ordinal()) == 0;
            addRenderableWidget(mark);
        }
    }

    private void confirm(SkillBranch branch) {
        minecraft.setScreen(new ConfirmScreen(answer -> {
            minecraft.setScreen(this);
            if (answer) {
                send(Action.SELECT, branch, false);
            }
        }, Component.translatable("skill.zombieworld.confirm_pick", Component.translatable(branch.translationKey())),
                Component.translatable("skill.zombieworld.confirm_pick_hint")));
    }

    @Override
    public void tick() {
        if (++refreshTicks >= 40) {
            refreshTicks = 0;
            send(Action.REFRESH, SkillBranch.NONE, false);
        }
    }

    static void send(Action action, SkillBranch branch, boolean open) {
        ModNetwork.sendSkillAction(new SkillActionPacket(action, branch, open));
    }

    @Override
    public void render(GuiGraphics graphics, int mx, int my, float partialTick) {
        renderBackground(graphics);
        graphics.fill(x, y, x + panelWidth, y + PANEL_HEIGHT, 0xF019211D);
        graphics.drawCenteredString(font, title, x + panelWidth / 2, y + 8, 0xE4F3DF);
        int cw = (panelWidth - 26) / 2;
        for (int i = 0; i < BRANCHES.length; i++) {
            SkillBranch branch = BRANCHES[i];
            int left = x + 9 + i % 2 * (cw + 8);
            int top = y + 22 + i / 2 * 59;
            int color = switch (branch) {
                case ASSAULT -> 0xF99682;
                case SCOUT -> 0xBACE8D;
                case MEDIC -> 0x8BD8C4;
                case ENGINEER -> 0xECCB83;
                default -> 0xD8DFC9;
            };
            graphics.fill(left, top, left + cw, top + 56, state.branch() == branch ? 0xFF36463A : 0xFF252C29);
            graphics.drawString(font, Component.translatable(branch.translationKey()), left + 5, top + 5, color, false);
            var detail = font.split(Component.translatable(branch.translationKey() + ".passive"), cw - 10);
            for (int line = 0; line < Math.min(2, detail.size()); line++) {
                graphics.drawString(font, detail.get(line), left + 5, top + 16 + line * 9, 0xCDD9CD, false);
            }
        }
        var status = Component.translatable("skill.zombieworld.progress", Component.translatable(state.branch().translationKey()),
                state.level(), state.xp(), state.nextXp());
        graphics.drawString(font, status, x + 9, y + 144, 0xEBEEDA, false);
        int barWidth = panelWidth - 18;
        int filled = state.level() == 8 ? barWidth : (int) (barWidth * (long) state.xp() / Math.max(1, state.nextXp()));
        graphics.fill(x + 9, y + 157, x + 9 + barWidth, y + 162, 0xFF384139);
        graphics.fill(x + 9, y + 157, x + 9 + filled, y + 162, 0xFF9BD773);
        var daily = Component.translatable("skill.zombieworld.daily", state.dailyXp(), state.rate());
        graphics.drawString(font, daily, x + 9, y + 169, 0xCDD9CD, false);
        if (state.branch() == SkillBranch.ENGINEER && state.level() == 8) {
            graphics.drawString(font, Component.translatable(state.extraContract()
                    ? "skill.zombieworld.extra_available" : "skill.zombieworld.extra_used"), x + 9, y + 181, 0xDBCD99, false);
        }
        StringJoiner remaining = new StringJoiner(" · ");
        for (Cooldown slot : Cooldown.values()) {
            int seconds = state.cooldowns().get(slot.ordinal());
            if (seconds > 0) {
                remaining.add(Component.translatable("skill.zombieworld.cd_" + slot.name().toLowerCase(java.util.Locale.ROOT), seconds).getString());
            }
        }
        graphics.drawString(font, font.plainSubstrByWidth(remaining.toString(), panelWidth - 18), x + 9, y + 192, 0xDAB97C, false);
        super.render(graphics, mx, my, partialTick);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(previous);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
