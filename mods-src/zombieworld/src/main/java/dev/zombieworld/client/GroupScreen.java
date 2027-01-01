package dev.zombieworld.client;

import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupCatalog;
import static dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupEntities;
import dev.zombieworld.groups.GroupRecruit;
import dev.zombieworld.net.GroupActionPacket;
import dev.zombieworld.net.GroupActionPacket.Action;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncGroupPacket;
import dev.zombieworld.net.SyncGroupPacket.Unit;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

public final class GroupScreen extends Screen {
    private enum Page { BASE, ROSTER, HIRE, OPERATIONS }

    private static final int PANEL_HEIGHT = 224;
    private static final int TEXT = 0xE1E7E4;
    private static final int MUTED = 0xA4AFAB;
    private static final int ALERT = 0xF7BB82;
    private static final int PANEL = 0xFF111A1C;
    private static final int CARD = 0xFF1B282A;
    private static final int BORDER = 0xFF3A5050;

    private final Screen previous;
    private SyncGroupPacket state;
    private Page page = Page.BASE;
    private int age;
    private int pageAge;
    private int left;
    private int top;
    private int panelWidth;
    private int content;
    private int contentWidth;
    private Palette palette = Palette.OLIVE;
    private int emblem;
    private int candidate;
    private Role role = Role.MEMBER;
    private Armor armor = Armor.LEATHER;
    private Weapon weapon = Weapon.AXE;
    private int selected;
    private boolean squad;
    private UUID fitting;
    private String draft = "";
    private String invite = "";
    private GroupRecruit preview;
    private Component feedback = Component.empty();
    private int feedbackTicks;

    private GroupScreen(SyncGroupPacket state, Screen previous) {
        super(label("title"));
        this.state = state;
        this.previous = previous;
    }

    public static void receive(SyncGroupPacket packet) {
        var client = Minecraft.getInstance();
        if (client.screen instanceof GroupScreen screen) {
            screen.update(packet);
        } else if (packet.open()) {
            client.setScreen(new GroupScreen(packet, client.screen));
        }
    }

    public static void notice(Component message) {
        if (Minecraft.getInstance().screen instanceof GroupScreen screen) {
            screen.feedback = message;
            screen.feedbackTicks = 110;
        }
    }

    private void update(SyncGroupPacket packet) {
        if (state.equals(packet)) return;
        boolean created = !state.name().equals(packet.name());
        boolean refresh = created || state.owner() != packet.owner() || state.nearTerminal() != packet.nearTerminal()
                || state.balance() != packet.balance() || rank(state.xp()) != rank(packet.xp())
                || !state.invitation().equals(packet.invitation()) || state.report() != packet.report()
                || !state.candidates().equals(packet.candidates())
                || (state.dispatchIn() == 0) != (packet.dispatchIn() == 0) || rosterChanged(state.recruits(), packet.recruits());
        state = packet;
        if (candidate >= state.candidates().size()) candidate = 0;
        if (fitting != null && refitting() == null) {
            fitting = null;
            page = Page.ROSTER;
        }
        if (created) {
            page = Page.BASE;
            selected = 0;
            pageAge = 0;
        }
        if (refresh) rebuildWidgets();
    }

    private static boolean rosterChanged(List<Unit> old, List<Unit> now) {
        if (old.size() != now.size()) return true;
        for (int i = 0; i < old.size(); i++) {
            Unit a = old.get(i);
            Unit b = now.get(i);
            if (!a.id().equals(b.id()) || a.operation() != b.operation() || a.ammo() != b.ammo()
                    || a.armor() != b.armor() || a.weapon() != b.weapon()) return true;
        }
        return false;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(452, width - 12);
        left = (width - panelWidth) / 2;
        top = Math.max(2, (height - PANEL_HEIGHT) / 2);
        content = left + 88;
        contentWidth = panelWidth - 98;
        if (state.name().isEmpty()) {
            registration();
            return;
        }
        for (Page tab : Page.values()) {
            var section = button(left + 8, 59 + tab.ordinal() * 30, 67, label(tab.name().toLowerCase(java.util.Locale.ROOT)),
                    () -> { page = tab; fitting = null; pageAge = 0; rebuildWidgets(); });
            section.active = tab != page;
        }
        switch (page) {
            case BASE -> base();
            case ROSTER -> roster();
            case HIRE -> hire();
            case OPERATIONS -> operations();
        }
    }

    private void registration() {
        int x = left + 22;
        int w = panelWidth - 44;
        EditBox box = addRenderableWidget(new EditBox(font, x, top + 83, w, 21, label("name_prompt")));
        box.setMaxLength(24);
        box.setValue(draft);
        box.setHint(label("name_prompt"));
        box.setResponder(value -> draft = value);
        int selectorWidth = (w - 8) / 2;
        button(x, 118, selectorWidth, Component.translatable(key(palette)).withStyle(style -> style.withColor(palette.color)), () -> {
            palette = next(Palette.values(), palette);
            rebuildWidgets();
        });
        button(x + selectorWidth + 8, 118, selectorWidth, label("emblem", emblem + 1), () -> {
            emblem = (emblem + 1) % EMBLEM_COUNT;
            rebuildWidgets();
        });
        Button register = button(x, 157, w, label("register", CREATION_PRICE), () ->
                send(Action.CREATE, draft, null, Order.HOME, Operation.CACHE));
        register.active = state.balance() >= CREATION_PRICE;
        if (!state.invitation().isEmpty()) {
            button(x, 183, w, label("accept"), () -> simple(Action.ACCEPT));
        }
    }

    private void base() {
        button(content, 134, contentWidth, label("location"), () -> simple(Action.LOCATE)).active = state.hasTerminal();
        if (state.owner()) {
            int actionWidth = 70;
            EditBox box = addRenderableWidget(new EditBox(font, content, top + 168, contentWidth - actionWidth - 7, 20, label("invite")));
            box.setMaxLength(16);
            box.setHint(label("player_name"));
            box.setValue(invite);
            box.setResponder(value -> invite = value);
            button(content + contentWidth - actionWidth, 168, actionWidth, label("invite"),
                    () -> send(Action.INVITE, invite, null, Order.HOME, Operation.CACHE));
        } else {
            button(content, 168, contentWidth, label("leave"), () -> simple(Action.LEAVE));
        }
    }

    private void roster() {
        if (state.recruits().isEmpty()) return;
        Unit unit = picked();
        selector(53, this::previousUnit, this::nextUnit);
        button(content, 131, contentWidth, label(squad ? "individual" : "all_nearby"),
                () -> { squad = !squad; rebuildWidgets(); });
        int split = (contentWidth - 6) / 2;
        for (Order order : Order.values()) {
            button(content + (order.ordinal() % 2) * (split + 6), 155 + (order.ordinal() / 2) * 22, split,
                    Component.translatable(key(order)), () -> {
                        minecraft.setScreen(null);
                        UUID id = squad ? null : unit.id();
                        if (order == Order.POST || order == Order.CLEAR) GroupOrderInput.arm(id, order);
                        else send(Action.ORDER, "", id, order, Operation.CACHE);
                    });
        }
        if (!squad && unit.health() >= 0 && unit.ammo() >= 0 && unit.ammo() < unit.weapon().supply) {
            Button resupply = button(content + contentWidth - 86, 106, 86, label("resupply", RESUPPLY_PRICE),
                    () -> send(Action.RESUPPLY, "", unit.id(), Order.HOME, Operation.CACHE));
            resupply.active = state.owner() && state.nearTerminal();
        }
        if (!squad && unit.health() >= 0 && state.owner() && state.nearTerminal()) {
            button(content + contentWidth - 88, 76, 88, label("refit"), () -> {
                fitting = unit.id();
                armor = unit.armor();
                weapon = unit.weapon();
                page = Page.HIRE;
                rebuildWidgets();
            });
        }
    }

    private void hire() {
        Unit unit = refitting();
        if (state.candidates().isEmpty() && unit == null) return;
        if (unit == null) {
            Button roleButton = button(content, 52, contentWidth, Component.translatable(key(role)),
                    () -> { role = next(Role.values(), role); rebuildWidgets(); });
            roleButton.setTooltip(Tooltip.create(label("role_switch")));
            selector(77, () -> changeCandidate(-1), () -> changeCandidate(1));
        } else {
            button(content, 52, contentWidth - 72, label("back_to_roster"), () -> {
                fitting = null;
                page = Page.ROSTER;
                rebuildWidgets();
            });
            button(content + contentWidth - 66, 52, 66, label("dismiss"), () ->
                    minecraft.setScreen(new ConfirmScreen(answer -> {
                        minecraft.setScreen(this);
                        if (answer) send(Action.DISMISS, "", unit.id(), Order.HOME, Operation.CACHE);
                    }, label("dismiss"), label("dismiss_confirm"))));
        }
        button(content + 69, 105, contentWidth - 69, Component.translatable(key(armor)), () -> {
            armor = next(Armor.values(), armor);
            rebuildWidgets();
        }).setTooltip(Tooltip.create(label("armor_switch", armor.price)));
        button(content + 69, 128, contentWidth - 69, Component.translatable(key(weapon)), () -> {
            weapon = next(Weapon.values(), weapon);
            rebuildWidgets();
        }).setTooltip(Tooltip.create(label("weapon_switch", weapon.price)));
        int price = unit == null ? price(role, armor, weapon) : refitPrice(unit.armor(), unit.weapon(), armor, weapon);
        Button enlist = button(content, 174, contentWidth, label(unit == null ? "hire_button" : "refit_button", price),
                () -> send(unit == null ? Action.HIRE : Action.REFIT, "", unit == null ? null : unit.id(), Order.HOME, Operation.CACHE));
        enlist.active = (unit == null ? canHire() : state.owner() && state.nearTerminal() && unit.health() > 0
                && (unit.armor() != armor || unit.weapon() != weapon)) && state.balance() >= price;
        preview = makePreview(unit == null ? state.candidates().get(candidate) : unit.skin(), armor, weapon);
    }

    private boolean canHire() {
        if (!state.owner() || !state.nearTerminal() || role.rank > rank(state.xp()) || state.candidates().isEmpty()) return false;
        if (role == Role.MEMBER) return memberCount() < capacity(state.xp());
        return state.recruits().stream().noneMatch(unit -> unit.role() == role);
    }

    private Unit refitting() {
        if (fitting == null) return null;
        return state.recruits().stream().filter(unit -> unit.id().equals(fitting)).findFirst().orElse(null);
    }

    private void operations() {
        int line = 67;
        for (Operation operation : Operation.values()) {
            Unit unit = unitFor(operation);
            Button deploy = button(content + contentWidth - 71, line, 71, label("deploy"),
                    () -> send(Action.DISPATCH, "", unit.id(), Order.HOME, operation));
            deploy.active = unit != null && unit.health() > 0 && unit.operation() == null
                    && state.dispatchIn() == 0 && state.report() == null && state.owner() && state.nearTerminal();
            line += 35;
        }
        if (state.report() != null) {
            button(content, 176, contentWidth, label("claim_report"), () -> simple(Action.CLAIM)).active =
                    state.owner() && state.nearTerminal();
        }
    }

    private void changeCandidate(int by) {
        candidate = Math.floorMod(candidate + by, state.candidates().size());
        rebuildWidgets();
    }

    private void previousUnit() {
        selected = Math.floorMod(selected - 1, state.recruits().size());
        squad = false;
        rebuildWidgets();
    }

    private void nextUnit() {
        selected = (selected + 1) % state.recruits().size();
        squad = false;
        rebuildWidgets();
    }

    private Unit picked() {
        selected = Math.max(0, Math.min(selected, state.recruits().size() - 1));
        return state.recruits().get(selected);
    }

    private static Component unitName(Unit unit) {
        return unit.callsign().isEmpty() ? Component.translatable(key(unit.role()))
                : Component.literal(unit.callsign()).append(" · ").append(Component.translatable(key(unit.role())));
    }

    private Unit unitFor(Operation operation) {
        return state.recruits().stream().filter(unit -> unit.role() == operation.role).findFirst().orElse(null);
    }

    private int memberCount() {
        return (int) state.recruits().stream().filter(unit -> unit.role() == Role.MEMBER).count();
    }

    private Button button(int x, int y, int w, Component text, Runnable press) {
        return addRenderableWidget(new FieldButton(x, top + y, w, text, press));
    }

    private final class FieldButton extends Button {
        FieldButton(int x, int y, int width, Component label, Runnable press) {
            super(x, y, width, 20, label, ignored -> press.run(), DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float delta) {
            int x = getX();
            int y = getY();
            int width = getWidth();
            int accent = state.name().isEmpty() ? palette.color : state.palette().color;
            int edge = active && isHoveredOrFocused() ? accent | 0xFF000000 : BORDER;
            int ink = active ? TEXT : MUTED;
            if (active && getMessage().getStyle().getColor() != null) ink = getMessage().getStyle().getColor().getValue();
            g.fill(x, y, x + width, y + 20, edge);
            g.fill(x + 1, y + 1, x + width - 1, y + 19,
                    !active ? PANEL : isHoveredOrFocused() ? 0xFF293C3D : CARD);
            String caption = font.plainSubstrByWidth(getMessage().getString(), width - 8);
            g.drawString(font, caption, x + (width - font.width(caption)) / 2, y + 6, ink, false);
        }
    }

    private void selector(int y, Runnable back, Runnable forward) {
        button(content, y, 22, Component.literal("‹"), back);
        button(content + contentWidth - 22, y, 22, Component.literal("›"), forward);
    }

    private void simple(Action action) {
        ModNetwork.sendGroupAction(GroupActionPacket.simple(action));
    }

    private void send(Action action, String text, UUID id, Order order, Operation operation) {
        int skin = state.candidates().isEmpty() ? 0 : state.candidates().get(candidate);
        ModNetwork.sendGroupAction(new GroupActionPacket(action, text, palette, emblem, skin, role, armor, weapon,
                id, order, operation));
    }

    private GroupRecruit makePreview(int skin, Armor armor, Weapon weapon) {
        if (minecraft.level == null) return null;
        GroupRecruit entity = GroupEntities.RECRUIT.get().create(minecraft.level);
        if (entity != null) entity.appearance(skin, state.palette(), state.emblem(), armor, weapon);
        return entity;
    }

    @Override
    public void tick() {
        age++;
        pageAge++;
        if (feedbackTicks > 0) feedbackTicks--;
        if (age % 40 == 0) simple(Action.REFRESH);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        renderBackground(g);
        int color = state.name().isEmpty() ? palette.color : state.palette().color;
        g.fill(left - 1, top - 1, left + panelWidth + 1, top + PANEL_HEIGHT + 1, BORDER);
        g.fill(left, top, left + panelWidth, top + PANEL_HEIGHT, PANEL);
        g.fillGradient(left, top, left + panelWidth, top + 42, 0xFF253B3D, PANEL);
        g.fill(left, top, left + (int) (panelWidth * Mth.clamp((age + delta) / 16F, 0F, 1F)), top + 2, color | 0xFF000000);
        g.fill(left + 9, top + 9, left + 37, top + 37, CARD);
        emblem(g, left + 11, top + 11, state.name().isEmpty() ? emblem : state.emblem(), color);
        text(g, state.name().isEmpty() ? label("title") : Component.literal(state.name()),
                left + 45, 10, panelWidth - 106, TEXT);
        text(g, state.name().isEmpty() ? label("new_team") : label("rank", rank(state.xp())), left + 45, 24, panelWidth - 110, color);
        String balance = "$" + state.balance();
        g.drawString(font, balance, left + panelWidth - 12 - font.width(balance), top + 12, color, false);

        if (state.name().isEmpty()) {
            text(g, label("registration_hint"), left + 22, 51, panelWidth - 44, MUTED);
            if (!state.invitation().isEmpty()) {
                text(g, label("invitation", state.invitation()), left + 22, 72, panelWidth - 44, color);
            } else {
                text(g, label("identity"), left + 22, 71, panelWidth - 44, color);
            }
        } else {
            g.fill(left + 81, top + 45, left + 82, top + 198, BORDER);
            int animated = (int) ((contentWidth - 1) * Mth.clamp((pageAge + delta) / 8F, 0F, 1F));
            g.fill(content, top + 43, content + animated, top + 44, color | 0xFF000000);
            switch (page) {
                case BASE -> renderBase(g, color);
                case ROSTER -> renderRoster(g, color);
                case HIRE -> renderHire(g, mx, my, color);
                case OPERATIONS -> renderOperations(g, color);
            }
        }

        g.fill(left + 5, top + 200, left + panelWidth - 5, top + 219, 0xFF192629);
        text(g, feedbackTicks > 0 ? feedback : label(state.nearTerminal() ? "local_link" : "remote_link"),
                left + 10, 206, panelWidth - 20, feedbackTicks > 0 ? ALERT : MUTED);
        super.render(g, mx, my, delta);
    }

    private void renderBase(GuiGraphics g, int color) {
        int xp = state.xp();
        int required = GroupCatalog.next(xp);
        int start = rankStart(xp);
        text(g, label("progress", xp, required), content, 54, contentWidth, TEXT);
        g.fill(content, top + 70, content + contentWidth, top + 76, BORDER);
        int fill = (int) (contentWidth * Mth.clamp((xp - start) / (float) Math.max(1, required - start), 0, 1));
        if (xp >= required) fill = contentWidth;
        g.fill(content, top + 70, content + fill, top + 76, color | 0xFF000000);
        text(g, label("garrison", memberCount(), capacity(xp)), content, 88, contentWidth, TEXT);
        text(g, Component.literal(String.join(" · ", state.members())), content, 103, contentWidth, MUTED);
        text(g, state.hasTerminal() ? label("coordinates_short", state.coordinates()) : label("build_terminal"),
                content, 120, contentWidth, state.hasTerminal() ? color : ALERT);
    }

    private void renderRoster(GuiGraphics g, int color) {
        if (state.recruits().isEmpty()) {
            text(g, label("empty_roster"), content, 64, contentWidth, MUTED);
            return;
        }
        Unit unit = picked();
        selectedText(g, 59, squad ? label("all_nearby") : unitName(unit), color);
        if (squad) {
            text(g, label("order_help"), content, 92, contentWidth, MUTED);
            return;
        }
        text(g, label("unit_count", selected + 1, state.recruits().size()), content, 79, contentWidth, MUTED);
        Component order = unit.operation() != null ? label("unit_away", minutes(unit.returnsIn()))
                : unit.health() < 0 ? label("unit_unloaded") : Component.translatable(key(unit.order()));
        text(g, order, content, 93, contentWidth, color);
        if (unit.health() >= 0) text(g, label("unit_stats", unit.health(), unit.ammo()), content, 110,
                contentWidth - (unit.ammo() < unit.weapon().supply ? 86 : 0), TEXT);
    }

    private void renderHire(GuiGraphics g, int mx, int my, int color) {
        Unit unit = refitting();
        if (state.candidates().isEmpty() && unit == null) {
            text(g, label("no_candidates"), content, 63, contentWidth, MUTED);
            return;
        }
        selectedText(g, 83, unit == null ? label("candidate", candidate + 1) : unitName(unit), color);
        int skin = unit == null ? state.candidates().get(candidate) : unit.skin();
        ResourceLocation texture = GroupCatalog.skin(skin);
        g.blit(texture, content + 51, top + 79, 0, 8, 8, 8, 8, 64, 64);
        g.blit(texture, content + 51, top + 79, 0, 40, 8, 8, 8, 64, 64);
        g.fill(content + 1, top + 100, content + 63, top + 170, CARD);
        if (preview != null) InventoryScreen.renderEntityInInventoryFollowsMouse(g, content + 33,
                top + 161, 31, content + 33 - mx, top + 126 - my, preview);
        Component status;
        if (!state.owner()) status = label("leader_only");
        else if (!state.nearTerminal()) status = label("need_terminal");
        else if (unit != null) status = label("refit_hint");
        else if (role.rank > rank(state.xp())) status = label("rank_required", role.rank);
        else if (!canHire()) status = label("roster_limit");
        else status = label("garrison", memberCount(), capacity(state.xp()));
        text(g, status, content + 70, 154, contentWidth - 70, canHire() ? MUTED : ALERT);
    }

    private void renderOperations(GuiGraphics g, int color) {
        if (state.report() != null) {
            text(g, label("report_coords", state.reportCoordinates()), content, 53, contentWidth, color);
        } else {
            text(g, state.dispatchIn() == 0 ? label("ops_ready") : label("ops_wait", minutes(state.dispatchIn())),
                    content, 53, contentWidth, MUTED);
        }
        int y = 67;
        for (Operation operation : Operation.values()) {
            g.fill(content - 2, top + y - 2, content + contentWidth, top + y + 29, CARD);
            int avail = contentWidth - 77;
            text(g, Component.translatable(key(operation)), content + 4, y + 1, avail, TEXT);
            Unit unit = unitFor(operation);
            Component detail = unit == null ? Component.translatable(key(operation.role))
                    : unit.operation() == operation ? label("unit_away", minutes(unit.returnsIn()))
                    : label("operation_cost", operation.minutes, operation.reward);
            text(g, detail, content + 4, y + 14, avail, color);
            y += 35;
        }
    }

    private void emblem(GuiGraphics g, int x, int y, int index, int color) {
        var texture = ResourceLocation.fromNamespaceAndPath("zombieworld", "textures/gui/group/emblem_" + index + ".png");
        g.setColor((color >> 16 & 255) / 255F, (color >> 8 & 255) / 255F, (color & 255) / 255F, 1);
        g.blit(texture, x, y, 0, 0, 24, 24, 24, 24);
        g.setColor(1, 1, 1, 1);
    }

    private void selectedText(GuiGraphics g, int y, Component component, int color) {
        String text = font.plainSubstrByWidth(component.getString(), contentWidth - 52);
        g.drawString(font, text, content + (contentWidth - font.width(text)) / 2, top + y, color, false);
    }

    private void text(GuiGraphics g, Component line, int x, int y, int width, int color) {
        if (width > 0) g.drawString(font, font.plainSubstrByWidth(line.getString(), width), x, top + y, color, false);
    }

    private static int minutes(int seconds) {
        return Math.max(1, (seconds + 59) / 60);
    }

    private static <E extends Enum<E>> E next(E[] options, E value) {
        return options[(value.ordinal() + 1) % options.length];
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("group.zombieworld." + key, args);
    }

    @Override
    public void onClose() { minecraft.setScreen(previous); }

    @Override
    public boolean isPauseScreen() { return false; }
}
