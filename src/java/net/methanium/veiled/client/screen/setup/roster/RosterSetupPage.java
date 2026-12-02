package net.methanium.veiled.client.screen.setup.roster;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.client.screen.book.screen.RoleInfoScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.setup.room.RoomPage;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.widgets.VerticalScrollState;
import net.methanium.veiled.client.setup.RosterDraftActions;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

public final class RosterSetupPage implements RoomPage {
    private static final int STEP = 24;
    private record Control(AbstractWidget widget, int y) {}
    private record Counter(Button button, RoleArchetype archetype, int delta) {}
    private record RoleRow(String id, Button included, Button details, Button explain) {}

    private final VerticalScrollState scroll = new VerticalScrollState();
    private final List<Control> controls = new ArrayList<>();
    private final List<Counter> counters = new ArrayList<>();
    private final List<RoleRow> rows = new ArrayList<>();
    private final java.util.Map<String, Button> presetButtons = new java.util.HashMap<>();
    private final java.util.Map<AbstractWidget, String> tooltipText = new java.util.IdentityHashMap<>();
    private RoomPageHost host;
    private EditBox search;
    private RoleArchetype filter;
    private RosterSetupView mountedRoster;
    private List<String> archetypes = List.of();
    private List<RoleSetupEntryView> filtered = List.of();
    private Button issues;
    private int contentHeight;

    public EditBox search() { return search; }

    @Override public void mount(RoomPageHost host) {
        this.host = host;
        rebuild(true);
    }

    @Override public void refresh() {
        if (host != null) reconcile();
    }

    @Override public void tick() { refresh(); }

    private void reconcile() {
        var model = SetupDashboardModel.get();
        var view = model.rosterView();
        if (view != mountedRoster) {
            var currentArchetypes = view == null ? List.<String>of() : view.archetypes().stream()
                .map(summary -> summary.archetype()).toList();
            var next = matchingRoles();
            var presets = view == null ? java.util.Set.<String>of() : view.presets().stream()
                .map(preset -> preset.id()).collect(java.util.stream.Collectors.toSet());
            if (!presetButtons.keySet().equals(presets) || !archetypes.equals(currentArchetypes)
                    || !filtered.stream().map(RoleSetupEntryView::role).toList()
                        .equals(next.stream().map(RoleSetupEntryView::role).toList())) {
                rebuild(true);
                return;
            }
            mountedRoster = view;
            filtered = next;
        }
        reconcileControls(model);
    }

    private void rebuild(boolean removeWidgets) {
        boolean searchFocused = search != null && host.screen().getFocused() == search;
        if (removeWidgets) host.clear(controls.stream().map(Control::widget));
        controls.clear();
        rows.clear();
        counters.clear();
        presetButtons.clear();
        tooltipText.clear();

        var model = SetupDashboardModel.get();
        var view = model.rosterView();
        mountedRoster = view;
        archetypes = view == null ? List.of() : view.archetypes().stream().map(summary -> summary.archetype()).toList();
        filtered = matchingRoles();
        int columns = columns();
        int cell = contentWidth() / columns;
        int x = left();
        for (int i = 0; i < archetypes.size(); i++) {
            var archetype = RoleArchetype.valueOf(archetypes.get(i));
            int right = x + (i % columns + 1) * cell;
            int top = 4 + i / columns * STEP;
            addCounter(archetype, -1, right - 40, top);
            addCounter(archetype, 1, right - 20, top);
        }
        int toolbar = 18 + (archetypes.size() + columns - 1) / columns * STEP;
        int part = (contentWidth() - 4) / 2;
        add(Button.builder(filter == null ? Component.translatable("screen.veiled.setup.all_archetypes") : name(filter), button -> {
            var values = RoleArchetype.values();
            filter = filter == null ? values[0] : filter.ordinal() + 1 == values.length ? null : values[filter.ordinal() + 1];
            rebuild(true);
        }).bounds(x, toolbar, part, 20).build());
        add(Button.builder(Component.translatable("screen.veiled.setup.role_pool_actions"),
            button -> open(new RolePoolActionsScreen(host.screen())))
            .bounds(x + part + 4, toolbar, part, 20).build());
        if (search == null) {
            search = new EditBox(Minecraft.getInstance().font, x, toolbar + STEP, contentWidth(), 20,
                Component.translatable("screen.veiled.setup.search_roles"));
            search.setHint(Component.translatable("screen.veiled.setup.search_roles"));
            search.setMaxLength(80);
            search.setResponder(value -> rebuild(true));
        }
        search.setX(x);
        search.setY(toolbar + STEP);
        search.setWidth(contentWidth());
        add(search);
        int listTop = toolbar + 2 * STEP;
        for (int i = 0; i < filtered.size(); i++) {
            var role = filtered.get(i).role();
            String id = role.id();
            int top = listTop + i * STEP;
            var included = add(Button.builder(Component.empty(), button -> {
                var rejected = RosterDraftActions.toggleRole(SetupDashboardModel.get(), id);
                if (rejected != null) ClientUiState.showPopup(rejected, 80);
                reconcile();
            }).bounds(x, top, 30, 20).build());
            var details = add(Button.builder(Component.empty(), button -> open(new RoleInfoScreen(host.screen(), role)))
                .bounds(x + 34, top, contentWidth() - 34, 20).build());
            var explain = add(Button.builder(Component.translatable("screen.veiled.roster_setup.explain"), button -> {
                var current = SetupDashboardModel.get();
                if (RosterEntryPresentation.validationCurrent(current))
                    open(new RoleSetupIssueScreen(host.screen(), issuesFor(id), 0, id));
            }).bounds(x + contentWidth() - 62, top, 62, 20).build());
            rows.add(new RoleRow(id, included, details, explain));
        }
        int issueY = listTop + filtered.size() * STEP;
        issues = add(Button.builder(Component.translatable("screen.veiled.roster_setup.issue_details"), button -> {
            var current = SetupDashboardModel.get().rosterView();
            if (current != null) open(new RoleSetupIssueScreen(host.screen(), current.issues(), 0));
        }).bounds(x, issueY, contentWidth(), 20).build());
        int presetY = issueY + STEP;
        if (view != null) for (var preset : view.presets()) {
            var button = add(Button.builder(Component.translatable("preset.veiled." + preset.id() + ".name"), ignored -> {
                if (SetupDashboardModel.get().editBlockedReason() == null)
                    net.methanium.veiled.client.setup.ClientSetupOperations.send(
                        new net.methanium.veiled.network.payload.setup.roster.ApplyRosterPresetPayload(preset.id()));
            }).bounds(x, presetY, contentWidth(), 20).build());
            presetButtons.put(preset.id(), button);
            presetY += STEP;
        }
        contentHeight = presetY;
        scroll.clamp(contentHeight, host.body().height());
        positionControls();
        reconcileControls(model);
        if (searchFocused && search.visible) host.screen().setFocused(search);
    }

    private void open(net.minecraft.client.gui.screens.Screen screen) {
        Minecraft.getInstance().gui.setScreen(RoomNavigation.child(host.screen(), screen));
    }

    private <W extends AbstractWidget> W add(W widget) {
        controls.add(new Control(widget, widget.getY()));
        host.add().accept(widget);
        return widget;
    }

    private void addCounter(RoleArchetype archetype, int delta, int x, int y) {
        var button = add(Button.builder(Component.literal(delta < 0 ? "-" : "+"), ignored -> {
            var rejected = RosterDraftActions.changeCount(SetupDashboardModel.get(), archetype, delta);
            if (rejected != null) ClientUiState.showPopup(rejected, 80);
            reconcile();
        }).bounds(x, y, 18, 16).build());
        counters.add(new Counter(button, archetype, delta));
    }

    private void positionControls() {
        for (var control : controls) host.position(control.widget(), control.y() - scroll.offset());
    }

    private void reconcileControls(SetupDashboardModel model) {
        for (var counter : counters) {
            var blocked = RosterDraftActions.countBlockedReason(model, counter.archetype(), counter.delta());
            counter.button().active = blocked == null;
            tooltip(counter.button(), blocked != null ? blocked : Component.translatable(counter.delta() < 0
                ? "screen.veiled.roster.decrease" : "screen.veiled.roster.increase", name(counter.archetype())));
        }
        var view = model.rosterView();
        if (view == null) return;
        var entries = new java.util.HashMap<String, RoleSetupEntryView>();
        for (var entry : view.roles()) entries.put(entry.role().id(), entry);
        boolean editable = model.editBlockedReason() == null;
        boolean validationCurrent = RosterEntryPresentation.validationCurrent(model);
        for (var preset : view.presets()) {
            var button = presetButtons.get(preset.id());
            if (button != null) button.active = editable && preset.supportsCurrentPlayerCount();
        }
        for (var row : rows) {
            var entry = entries.get(row.id());
            if (entry == null) continue;
            boolean enabled = model.enabled(entry);
            if (!row.details().visible) continue;
            row.included().active = editable;
            row.included().setMessage(Component.literal(enabled ? "[x]" : "[ ]"));
            tooltip(row.included(), RosterEntryPresentation.toggleTooltip(model, entry));
            var label = VeiledRoleText.roleName(entry.role()).copy().append(" · ").append(RosterEntryPresentation.eligibility(model, entry));
            row.details().setMessage(label);
            tooltip(row.details(), label);
            boolean explain = enabled && entry.impossible() && validationCurrent && !issuesFor(row.id()).isEmpty();
            row.explain().visible = explain;
            clearHiddenFocus(row.explain());
            row.details().setWidth(contentWidth() - 34 - (explain ? 66 : 0));
        }
        issues.visible = validationCurrent && !view.issues().isEmpty() && insideBody(issues);
        clearHiddenFocus(issues);
    }

    private void clearHiddenFocus(AbstractWidget widget) {
        if (!widget.visible && host.screen().getFocused() == widget) {
            host.screen().setFocused(null);
            host.screen().setDragging(false);
        }
    }

    private boolean insideBody(AbstractWidget widget) {
        return widget.getX() >= host.body().left() && widget.getRight() <= host.body().right()
            && widget.getY() >= host.body().top() && widget.getBottom() <= host.body().bottom();
    }

    private void tooltip(AbstractWidget widget, Component text) {
        String value = text.getString();
        if (!value.equals(tooltipText.put(widget, value))) widget.setTooltip(Tooltip.create(text));
    }

    private List<RoleSetupEntryView> matchingRoles() {
        var view = SetupDashboardModel.get().rosterView();
        if (view == null) return List.of();
        var byId = view.roles().stream().collect(java.util.stream.Collectors.toMap(entry -> entry.role().id(), entry -> entry));
        var query = search == null ? "" : search.getValue();
        return RolePickerSearch.filter(view.roles().stream().map(RoleSetupEntryView::role).toList(), query,
            role -> VeiledRoleText.roleName(role).getString()).stream().map(role -> byId.get(role.id()))
            .filter(entry -> filter == null || entry.role().archetype().equals(filter.name())).toList();
    }

    private List<RoleSetupIssueView> issuesFor(String id) {
        var view = SetupDashboardModel.get().rosterView();
        return view == null ? List.of() : view.issues().stream().filter(issue -> issue.affectedPublicRoleIds().contains(id)).toList();
    }

    @Override public boolean scroll(double amount) {
        if (!scroll.scroll(amount, contentHeight, host.body().height())) return false;
        positionControls();
        reconcileControls(SetupDashboardModel.get());
        return true;
    }

    @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        var model = SetupDashboardModel.get();
        var view = model.rosterView();
        if (view == null || host.body().height() == 0) return;
        var font = Minecraft.getInstance().font;
        int columns = columns();
        int cell = contentWidth() / columns;
        int origin = host.body().top() + 4 - scroll.offset();
        host.extract(graphics, mouseX, mouseY, () -> {
            Component tooltip = null;
            for (int i = 0; i < archetypes.size(); i++) {
                var archetype = RoleArchetype.valueOf(archetypes.get(i));
                int x = left() + i % columns * cell;
                int y = origin + i / columns * STEP;
                var title = name(archetype).append(" ").append(Integer.toString(model.count(archetype)));
                graphics.text(font, font.substrByWidth(title, Math.max(1, cell - 42)).getString(), x, y + 4, 0xFFFFFFFF, false);
                if (host.body().contains(mouseX, mouseY) && mouseX >= x && mouseX < x + cell - 40 && mouseY >= y && mouseY < y + 16) {
                    long candidates = view.roles().stream().filter(role -> role.role().archetype().equals(archetype.name()))
                        .filter(model::enabled).count();
                    tooltip = name(archetype).append("\n").append(Component.translatable("screen.veiled.roster.slots", model.count(archetype)))
                        .append("\n").append(Component.translatable("screen.veiled.roster.candidates", candidates));
                }
            }
            int count = Arrays.stream(RoleArchetype.values()).mapToInt(model::count).sum();
            int totalY = origin + (archetypes.size() + columns - 1) / columns * STEP;
            graphics.text(font, Component.translatable("screen.veiled.roster.slot_total", count, view.playerCount()),
                left(), totalY, 0xFFCCCCCC, false);
            return tooltip;
        });
    }

    private int contentWidth() { return Math.min(640, Math.max(0, host.body().width() - 16)); }
    private int left() { return host.body().left() + (host.body().width() - contentWidth()) / 2; }
    private int columns() { return host.body().width() >= 640 ? 4 : 2; }
    private static net.minecraft.network.chat.MutableComponent name(RoleArchetype archetype) {
        return Component.translatable("archetype.veiled." + archetype.name().toLowerCase(Locale.ROOT));
    }
}
