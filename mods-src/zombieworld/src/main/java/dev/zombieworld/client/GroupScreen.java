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
    private enum Page { BASE, ROSTER, HIRE, OPERATIONS, HQ, DIPLOMACY }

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
    private int step;
    private int escortCount;
    private int operationIndex;
    private int diplomatIndex;
    private Order assignment = Order.HOME;
    private Post post = Post.GATE;
    private Profile profile = Profile.OUTPOST;
    private Armor uniformArmor;
    private Weapon uniformWeapon;
    private String deposit = "100";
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
        resetLoadout();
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
        boolean settingsChanged = state.hq().armor() != packet.hq().armor() || state.hq().weapon() != packet.hq().weapon();
        boolean created = !state.name().equals(packet.name());
        boolean refresh = created || state.owner() != packet.owner() || state.nearTerminal() != packet.nearTerminal()
                || state.balance() != packet.balance() || rank(state.xp()) != rank(packet.xp())
                || !state.invitation().equals(packet.invitation()) || state.report() != packet.report()
                || !state.candidates().equals(packet.candidates())
                || state.hq().profile() != packet.hq().profile() || state.hq().treasury() != packet.hq().treasury()
                || state.standings().size() != packet.standings().size()
                || (state.dispatchIn() == 0) != (packet.dispatchIn() == 0) || rosterChanged(state.recruits(), packet.recruits());
        state = packet;
        if (created || settingsChanged) resetLoadout();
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
                    || a.armor() != b.armor() || a.weapon() != b.weapon() || a.missing() != b.missing()
                    || a.wounded() != b.wounded() || a.escort() != b.escort()) return true;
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
            var section = button(left + 8, 50 + tab.ordinal() * 24, 67, label(tab.name().toLowerCase(java.util.Locale.ROOT)),
                    () -> {
                        page = tab;
                        fitting = null;
                        if (tab == Page.HIRE) resetLoadout();
                        pageAge = 0;
                        rebuildWidgets();
                    });
            section.active = tab != page;
        }
        switch (page) {
            case BASE -> base();
            case ROSTER -> roster();
            case HIRE -> hire();
            case OPERATIONS -> operations();
            case HQ -> headquarters();
            case DIPLOMACY -> diplomacy();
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
            button(content, 154, contentWidth, label("field_supply"), () -> simple(Action.SUPPLY_DROP)).active =
                    state.nearTerminal() && Math.max(state.balance(), state.hq().treasury()) >= 300;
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
                step = 1;
                armor = unit.armor();
                weapon = unit.weapon();
                page = Page.HIRE;
                rebuildWidgets();
            });
        }
    }

    private void resetLoadout() {
        armor = uniformArmor = state.hq().armor();
        weapon = uniformWeapon = state.hq().weapon();
        profile = state.hq().profile() == Profile.NONE ? Profile.OUTPOST : state.hq().profile();
        step = 0;
        assignment = Order.HOME;
    }

    private void hire() {
        Unit unit = refitting();
        if (state.candidates().isEmpty() && unit == null) return;
        int first = unit == null ? 0 : 1;
        if (step == 0) {
            button(content + 74, 99, contentWidth - 74, Component.translatable(key(role)),
                    () -> { role = next(Role.values(), role); rebuildWidgets(); });
            int half = (contentWidth - 80) / 2;
            button(content + 74, 125, half, Component.literal("‹"), () -> changeCandidate(-1));
            button(content + 80 + half, 125, half, Component.literal("›"), () -> changeCandidate(1));
        } else if (step == 1 || step == 2) {
            selectorAt(content + 74, contentWidth - 74, 118, direction -> {
                if (step == 1) armor = cycle(Armor.values(), armor, direction);
                else weapon = cycle(Weapon.values(), weapon, direction);
                rebuildWidgets();
            });
        } else if (unit != null) {
            int repair = state.hq().profile() == Profile.WORKSHOP ? 80 : 100;
            button(content + 74, 113, contentWidth - 74, label("repair_button", repair), () ->
                    send(Action.REPAIR, "", unit.id(), Order.HOME, Operation.CACHE)).active =
                    state.owner() && state.nearTerminal() && !unit.wounded() && unit.health() > 0
                    && Math.max(state.balance(), state.hq().treasury()) >= repair;
        } else {
            button(content + 74, 113, contentWidth - 74, Component.translatable(key(assignment)), () -> {
                assignment = assignment == Order.POST ? Order.HOME : Order.POST;
                rebuildWidgets();
            });
        }
        if (unit != null && step == first) {
            button(content + contentWidth - 65, 51, 65, label("dismiss"), () ->
                    minecraft.setScreen(new ConfirmScreen(answer -> {
                        minecraft.setScreen(this);
                        if (answer) send(Action.DISMISS, "", unit.id(), Order.HOME, Operation.CACHE);
                    }, label("dismiss"), label("dismiss_confirm"))));
        }
        int half = (contentWidth - 6) / 2;
        button(content, 174, half, label("back"), () -> {
            if (step > first) step--;
            else { fitting = null; page = Page.ROSTER; }
            rebuildWidgets();
        });
        if (step < 3) {
            button(content + half + 6, 174, half, label("next"), () -> { step++; rebuildWidgets(); });
        } else {
            int price = quote(unit);
            Button enlist = button(content + half + 6, 174, half,
                    label(unit == null ? "hire_button" : "refit_button", price),
                    () -> send(unit == null ? Action.HIRE : Action.REFIT, "", unit == null ? null : unit.id(), assignment, Operation.CACHE));
            enlist.active = (unit == null ? canHire() : state.owner() && state.nearTerminal() && unit.health() > 0
                    && !unit.wounded() && (unit.armor() != armor || unit.weapon() != weapon))
                    && Math.max(state.balance(), state.hq().treasury()) >= price;
        }
        preview = makePreview(unit == null ? state.candidates().get(candidate) : unit.skin(), armor, weapon);
    }

    private int quote(Unit unit) {
        if (unit == null) return price(role, armor, weapon);
        int cost = refitPrice(unit.armor(), unit.weapon(), armor, weapon);
        return state.hq().profile() == Profile.WORKSHOP ? (cost * 4 + 4) / 5 : cost;
    }

    private void selectorAt(int x, int w, int y, java.util.function.IntConsumer turn) {
        button(x, y, 22, Component.literal("‹"), () -> turn.accept(-1));
        button(x + w - 22, y, 22, Component.literal("›"), () -> turn.accept(1));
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

    private Operation operation() {
        Operation[] options = switch (state.hq().profile()) {
            case OUTPOST -> new Operation[]{Operation.CACHE, Operation.EVACUATION, Operation.ROADBLOCK, Operation.DEFENSE};
            case WORKSHOP -> new Operation[]{Operation.CACHE, Operation.EVACUATION, Operation.ROADBLOCK, Operation.PARTS};
            case RADIO_NODE -> new Operation[]{Operation.CACHE, Operation.EVACUATION, Operation.ROADBLOCK, Operation.SOS};
            default -> new Operation[]{Operation.CACHE, Operation.EVACUATION, Operation.ROADBLOCK};
        };
        return options[Math.floorMod(operationIndex, options.length)];
    }

    private void operations() {
        selectorAt(content, contentWidth, 74, direction -> { operationIndex += direction; rebuildWidgets(); });
        Operation mission = operation();
        Unit unit = unitFor(mission);
        int half = (contentWidth - 6) / 2;
        button(content, 114, half, label("escort_count", escortCount), () -> {
            escortCount = (escortCount + 1) % 3;
            rebuildWidgets();
        });
        button(content + half + 6, 114, half, label("deploy"), () -> sendExtended(Action.DISPATCH, "", unit.id(),
                Order.HOME, mission, post, profile, escortCount, armor, weapon)).active =
                unit != null && unit.health() > 0 && !unit.wounded() && unit.operation() == null
                && state.dispatchIn() == 0 && state.report() == null && state.owner() && state.nearTerminal();
        if (state.recruits().stream().anyMatch(Unit::missing)) {
            button(content, 173, half, label("recall"), () -> simple(Action.RECALL)).active = state.owner() && state.nearTerminal();
            button(content + half + 6, 173, half, label("rescue"), () -> simple(Action.RESCUE));
        } else if (state.report() != null) {
            button(content, 173, contentWidth, label("claim_report"), () -> simple(Action.CLAIM)).active =
                    state.owner() && state.nearTerminal();
        }
    }

    private void headquarters() {
        int half = (contentWidth - 6) / 2;
        EditBox box = addRenderableWidget(new EditBox(font, content, top + 68, half, 20, label("deposit")));
        box.setMaxLength(6);
        box.setFilter(value -> value.matches("[0-9]*"));
        box.setValue(deposit);
        box.setResponder(value -> deposit = value);
        button(content + half + 6, 68, half, label("deposit"), () ->
                sendExtended(Action.DEPOSIT, "", null, Order.HOME, Operation.CACHE, post, profile,
                        deposit.isEmpty() ? 0 : Integer.parseInt(deposit), armor, weapon));
        boolean manager = state.owner() && state.nearTerminal();
        button(content, 92, half, Component.translatable(key(uniformArmor)), () -> {
            uniformArmor = next(Armor.values(), uniformArmor); rebuildWidgets();
        }).active = manager;
        button(content + half + 6, 92, half, Component.translatable(key(uniformWeapon)), () -> {
            uniformWeapon = next(Weapon.values(), uniformWeapon); rebuildWidgets();
        }).active = manager;
        button(content, 116, half, label("uniform"), () -> sendExtended(Action.UNIFORM, "", null, Order.HOME,
                Operation.CACHE, post, profile, 0, uniformArmor, uniformWeapon)).active = manager;
        button(content + half + 6, 116, half, label("redeem"), () -> simple(Action.REDEEM)).active = manager;
        button(content, 140, half, Component.translatable(key(profile)), () -> {
            profile = next(Profile.values(), profile);
            if (profile == Profile.NONE) profile = Profile.OUTPOST;
            rebuildWidgets();
        }).active = manager && rank(state.xp()) >= 2;
        button(content + half + 6, 140, half, label("save_profile"), () -> sendExtended(Action.PROFILE, "", null,
                Order.HOME, Operation.CACHE, post, profile, 0, armor, weapon)).active = manager && rank(state.xp()) >= 2;
        boolean set = (state.hq().posts() & 1 << post.ordinal()) != 0;
        button(content, 164, half, Component.translatable(key(post)).append(set ? " ✓" : ""), () -> {
            post = next(Post.values(), post); rebuildWidgets();
        }).active = manager;
        button(content + half + 6, 164, half, label("bind_post"), () -> {
            minecraft.setScreen(null);
            GroupOrderInput.arm(post);
        }).active = manager;
    }

    private SyncGroupPacket.Standing standing() {
        return state.standings().get(Math.floorMod(diplomatIndex, state.standings().size()));
    }

    private void diplomacy() {
        if (state.standings().isEmpty()) return;
        selectorAt(content, contentWidth, 62, direction -> { diplomatIndex += direction; rebuildWidgets(); });
        var target = standing();
        int half = (contentWidth - 6) / 2;
        if (target.name().equals("!iron_dogs") || !state.owner()) return;
        button(content, 123, half, label("ally"), () -> send(Action.PROPOSE_ALLY, target.name(), null, Order.HOME, Operation.CACHE));
        button(content + half + 6, 123, half, label("peace"), () ->
                send(Action.PROPOSE_PEACE, target.name(), null, Order.HOME, Operation.CACHE));
        button(content, 149, contentWidth, label("declare_war"), () -> minecraft.setScreen(new ConfirmScreen(answer -> {
            minecraft.setScreen(this);
            if (answer) send(Action.DECLARE_WAR, target.name(), null, Order.HOME, Operation.CACHE);
        }, label("declare_war"), label("war_confirm", target.name()))));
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
        sendExtended(action, text, id, order, operation, post, profile, 0, armor, weapon);
    }

    private void sendExtended(Action action, String text, UUID id, Order order, Operation operation,
                              Post chosenPost, Profile chosenProfile, int amount, Armor armor, Weapon weapon) {
        int skin = state.candidates().isEmpty() ? 0 : state.candidates().get(candidate);
        ModNetwork.sendGroupAction(new GroupActionPacket(action, text, palette, emblem, skin, role, armor, weapon,
                id, order, operation, chosenPost, chosenProfile, amount));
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
                case HQ -> renderHeadquarters(g, color);
                case DIPLOMACY -> renderDiplomacy(g, color);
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
        Component order = unit.wounded() ? label("wounded_short") : unit.missing() ? label("missing", unit.lastPosition())
                : unit.escort() ? label("escort_away") : unit.operation() != null ? label("unit_away", minutes(unit.returnsIn()))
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
        text(g, label("loadout_step_" + step), content, 56, contentWidth - (unit == null ? 0 : 68), color);
        int skin = unit == null ? state.candidates().get(candidate) : unit.skin();
        ResourceLocation texture = GroupCatalog.skin(skin);
        g.blit(texture, content + 49, top + 80, 0, 8, 8, 8, 8, 64, 64);
        g.blit(texture, content + 49, top + 80, 0, 40, 8, 8, 8, 64, 64);
        g.fill(content + 1, top + 76, content + 66, top + 170, CARD);
        if (preview != null) InventoryScreen.renderEntityInInventoryFollowsMouse(g, content + 34,
                top + 157, 35, content + 34 - mx, top + 118 - my, preview);
        Component caption = switch (step) {
            case 0 -> label("candidate", candidate + 1);
            case 1 -> Component.translatable(key(armor));
            case 2 -> Component.translatable(key(weapon));
            default -> label("loadout_cost", quote(unit));
        };
        text(g, caption, content + 74, 83, contentWidth - 74, TEXT);
        if (step == 2) {
            text(g, label("weapon_stats", weapon.range, weapon.supply), content + 74, 101, contentWidth - 74, MUTED);
        } else if (step == 1) {
            text(g, label("armor_switch", armor.price), content + 74, 101, contentWidth - 74, MUTED);
        }
        Component status = !state.owner() ? label("leader_only")
                : !state.hasTerminal() ? label("build_terminal")
                : !state.nearTerminal() ? label("need_terminal")
                : unit != null ? label("refit_hint") : role.rank > rank(state.xp()) ? label("rank_required", role.rank)
                : !canHire() ? label("roster_limit") : label("garrison", memberCount(), capacity(state.xp()));
        text(g, status, content + 74, 153, contentWidth - 74, MUTED);
    }

    private void renderOperations(GuiGraphics g, int color) {
        Operation operation = operation();
        Unit unit = unitFor(operation);
        text(g, state.report() != null ? label("report_coords", state.reportCoordinates())
                : state.dispatchIn() == 0 ? label("ops_ready") : label("ops_wait", minutes(state.dispatchIn())),
                content, 53, contentWidth, MUTED);
        selectedText(g, 80, Component.translatable(key(operation)), color);
        text(g, label("operation_cost", operation.minutes, operation.reward + 25 * escortCount), content, 101, contentWidth, TEXT);
        text(g, unit == null ? Component.translatable(key(operation.role)) : unitName(unit), content, 144, contentWidth, color);
        for (Unit active : state.recruits()) {
            if (active.missing()) {
                text(g, label("missing", active.lastPosition()), content, 158, contentWidth, ALERT);
                break;
            }
            if (active.operation() != null)
                text(g, label("unit_away", minutes(active.returnsIn())), content, 158, contentWidth, MUTED);
        }
    }

    private void renderHeadquarters(GuiGraphics g, int color) {
        text(g, label("treasury", state.hq().treasury()), content, 54, contentWidth, color);
        Component situation = state.hq().raidIn() > 0 ? label("raid_timer", state.hq().raidIn())
                : state.hq().alarmIn() > 0 ? label("alarm_active", state.hq().alarmIn())
                : state.hq().lastDogs().isEmpty() ? label("no_sightings") : label("last_dogs", state.hq().lastDogs());
        text(g, situation, content, 189, contentWidth, state.hq().alarmIn() > 0 ? ALERT : MUTED);
    }

    private void renderDiplomacy(GuiGraphics g, int color) {
        if (state.standings().isEmpty()) return;
        var target = standing();
        boolean dogs = target.name().equals("!iron_dogs");
        selectedText(g, 68, dogs ? label("iron_dogs") : Component.literal(target.name()), color);
        Component status = Component.translatable(key(target.relation()));
        text(g, status, content, 91, contentWidth, target.relation() == Relation.WAR ? ALERT : color);
        Component detail = target.startsIn() > 0 ? label("war_timer", target.startsIn())
                : target.truceIn() > 0 ? label("truce_timer", target.truceIn())
                : target.offer() == Action.PROPOSE_ALLY ? label("received_ally")
                : target.offer() == Action.PROPOSE_PEACE ? label("received_peace")
                : dogs ? label("permanent_war") : Component.empty();
        text(g, detail, content, 106, contentWidth, MUTED);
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
        return cycle(options, value, 1);
    }

    private static <E extends Enum<E>> E cycle(E[] options, E value, int direction) {
        return options[Math.floorMod(value.ordinal() + direction, options.length)];
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("group.zombieworld." + key, args);
    }

    @Override
    public void onClose() { minecraft.setScreen(previous); }

    @Override
    public boolean isPauseScreen() { return false; }
}
