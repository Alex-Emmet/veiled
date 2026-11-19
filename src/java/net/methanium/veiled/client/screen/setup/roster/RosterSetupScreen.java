package net.methanium.veiled.client.screen.setup.roster;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.book.screen.RoleInfoScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.SetupLayout;
import net.methanium.veiled.client.screen.setup.dashboard.SetupScreen;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.client.setup.ClientRosterSetupState;
import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RosterSetupScreen extends SetupScreen {
    private int page;
    private String query = "";
    private RoleArchetype selectedArchetype;
    private EditBox searchBox;
    private final List<AbstractWidget> roleWidgets = new ArrayList<>();
    public RosterSetupScreen() { this(null); }
    public RosterSetupScreen(Screen back) { super(back, Component.translatable("screen.veiled.roster_setup")); }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (getFocused() == searchBox && searchBox != null && minecraft.options.keyInventory.matches(event))
            return searchBox.keyPressed(event);
        return super.keyPressed(event);
    }
    @Override public void refreshFromView() { refresh(); }
    public void refresh() {
        boolean focused = searchBox != null && getFocused() == searchBox;
        int cursor = searchBox == null ? 0 : searchBox.getCursorPosition();
        clearWidgets(); init();
        if (focused && searchBox != null) {
            setFocused(searchBox); searchBox.setCursorPosition(Math.min(cursor, query.length()));
            searchBox.setHighlightPos(searchBox.getCursorPosition());
        }
    }
    @Override protected void init() {
        roleWidgets.clear();
        int w = Math.min(640, width - 24), x = (width - w) / 2;
        var view = SetupDashboardModel.get().rosterView();
        if (view != null) {
            int columns = width >= 640 ? 4 : 2;
            int cell = w / columns;
            for (int i = 0; i < view.archetypes().size(); i++) {
                var summary = view.archetypes().get(i);
                var archetype = RoleArchetype.valueOf(summary.archetype());
                int left = x + i % columns * cell;
                int top = 28 + i / columns * archetypeRowHeight();
                var tooltip = Tooltip.create(archetypeName(archetype).copy().append(" · ")
                    .append(net.methanium.veiled.client.presentation.ClientText.count(summary.enabledCandidates(), "screen.veiled.roster_setup.enabled_candidates")));
                Button minus = addRenderableWidget(Button.builder(Component.literal("-"), ignored -> changeArchetypeCount(view, archetype, -1))
                    .bounds(left + cell - 40, top, 18, 14).build());
                minus.active = !SetupDashboardModel.get().busy() && SetupDashboardModel.get().count(archetype) > 0; minus.setTooltip(tooltip);
                Button plus = addRenderableWidget(Button.builder(Component.literal("+"), ignored -> changeArchetypeCount(view, archetype, 1))
                    .bounds(left + cell - 20, top, 18, 14).build());
                plus.setTooltip(tooltip);
                plus.active = !SetupDashboardModel.get().busy();
            }
        }
        addRenderableWidget(Button.builder(selectedArchetype == null ? Component.translatable("screen.veiled.setup.all_archetypes")
            : archetypeName(selectedArchetype), ignored -> {
                selectedArchetype = selectedArchetype == null ? RoleArchetype.values()[0]
                    : selectedArchetype.ordinal() + 1 == RoleArchetype.values().length ? null : RoleArchetype.values()[selectedArchetype.ordinal() + 1];
                page = 0; refresh();
            }).bounds(x, headerBottom(), (w - 6) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.role_pool_actions"), ignored ->
            minecraft.gui.setScreen(new RolePoolActionsScreen(this)))
            .bounds(x + (w + 6) / 2, headerBottom(), (w - 6) / 2, 20).build());
        searchBox = new EditBox(font, x, headerBottom() + 24, w, 20, Component.translatable("screen.veiled.setup.search_roles"));
        searchBox.setHint(Component.translatable("screen.veiled.setup.search_roles"));
        searchBox.setMaxLength(80); searchBox.setValue(query);
        addRenderableWidget(searchBox);
        searchBox.setResponder(value -> { query = value; page = 0; rebuildRoleList(); });
        if (!embedded) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(x, SetupLayout.footerY(height), w, 20).build());
        rebuildRoleList();
    }
    private int roleListTop() { return searchBox.getY() + searchBox.getHeight() + 6; }
    private int archetypeRowHeight() {
        var view = SetupDashboardModel.get().rosterView();
        return archetypeRowHeight(width, height, view == null ? 1 : view.archetypes().size());
    }
    static int archetypeRowHeight(int width, int height, int archetypes) {
        int rows = (archetypes + (width >= 640 ? 4 : 2) - 1) / (width >= 640 ? 4 : 2);
        return height - 80 - (92 + rows * 36) >= 3 * 22 ? 36 : 22;
    }
    private int headerBottom() {
        var view = SetupDashboardModel.get().rosterView();
        int columns = width >= 640 ? 4 : 2;
        return 28 + (view == null ? 1 : (view.archetypes().size() + columns - 1) / columns) * archetypeRowHeight() + 14;
    }
    private boolean showStatus() { return height - roleListTop() >= 80 + 3 * 22; }
    private int visibleRoleRows() { return visibleRoleRows(height, roleListTop()); }
    static int visibleRoleRows(int height, int listTop) {
        int footer = height - listTop >= 80 + 3 * 22 ? 80 : 54;
        return Math.max(0, (height - footer - listTop) / 22);
    }
    private List<RoleSetupEntryView> filtered() {
        var view = SetupDashboardModel.get().rosterView();
        if (view == null) return List.of();
        var byId = view.roles().stream().collect(java.util.stream.Collectors.toMap(entry -> entry.role().id(), entry -> entry));
        return RolePickerSearch.filter(view.roles().stream().map(RoleSetupEntryView::role).toList(), query,
            role -> VeiledRoleText.roleName(role).getString()).stream().map(role -> byId.get(role.id()))
            .filter(entry -> selectedArchetype == null || entry.role().archetype().equals(selectedArchetype.name())).toList();
    }
    private void rebuildRoleList() {
        roleWidgets.forEach(this::removeWidget); roleWidgets.clear();
        int w = Math.min(640, width - 24), x = (width - w) / 2, perPage = visibleRoleRows();
        var roles = filtered();
        int pages = perPage == 0 ? 1 : Math.max(1, (roles.size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * perPage; i < Math.min(roles.size(), (page + 1) * perPage); i++) {
            var entry = roles.get(i); int y = roleListTop() + (i - page * perPage) * 22;
            boolean enabled = SetupDashboardModel.get().enabled(entry);
            var checkbox = Button.builder(Component.literal(enabled ? "[x]" : "[ ]"), ignored ->
                net.methanium.veiled.client.setup.ClientSetupOperations.send(new SetRoleEnabledPayload(entry.role().id(), !enabled)))
                .bounds(x, y, 30, 20).build();
            checkbox.setTooltip(Tooltip.create(Component.translatable(entry.enabled()
                ? "tooltip.veiled.roster.role.disable" : "tooltip.veiled.roster.role.enable")));
            roleWidgets.add(addRenderableWidget(checkbox));
            Component name = VeiledRoleText.roleName(entry.role());
            var model = SetupDashboardModel.get();
            boolean checking = model.dirty() && model.preview() == null;
            name = name.copy().append(" · ").append(checking
                ? Component.translatable("screen.veiled.roster_setup.checking") : eligibilityText(entry));
            var issues = viewIssuesFor(entry.role().id());
            boolean explain = !checking && entry.impossible() && !issues.isEmpty();
            var info = Button.builder(name, ignored -> minecraft.gui.setScreen(new RoleInfoScreen(this, entry.role())))
                .bounds(x + 34, y, w - 34 - (explain ? 66 : 0), 20).build();
            info.setTooltip(Tooltip.create(name)); roleWidgets.add(addRenderableWidget(info));
            if (explain) roleWidgets.add(addRenderableWidget(Button.builder(
                Component.translatable("screen.veiled.roster_setup.explain"), ignored -> minecraft.gui.setScreen(
                    new RoleSetupIssueScreen(this, issues, 0, entry.role().id())))
                .bounds(x + w - 62, y, 62, 20).build()));
        }
        if (page > 0) roleWidgets.add(addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { page--; rebuildRoleList(); })
            .bounds(x, height - 54, 24, 20).build()));
        if (page + 1 < pages) roleWidgets.add(addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { page++; rebuildRoleList(); })
            .bounds(x + w - 24, height - 54, 24, 20).build()));
        var view = SetupDashboardModel.get().rosterView();
        if (view != null && !view.issues().isEmpty()) roleWidgets.add(addRenderableWidget(Button.builder(
            Component.translatable("screen.veiled.roster_setup.issue_details"), ignored ->
                minecraft.gui.setScreen(new RoleSetupIssueScreen(this, view.issues(), 0)))
            .bounds(x + 30, height - 54, w - 60, 20).build()));
    }
    private List<net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView> viewIssuesFor(String roleId) {
        var view = SetupDashboardModel.get().rosterView();
        return view == null ? List.of() : view.issues().stream()
            .filter(issue -> issue.affectedPublicRoleIds().contains(roleId)).toList();
    }
    private static Component archetypeName(RoleArchetype archetype) {
        return Component.translatable("archetype.veiled." + archetype.name().toLowerCase(Locale.ROOT));
    }
    public static Component eligibilityText(RoleSetupEntryView entry) {
        return Component.translatable("screen.veiled.roster_setup." + (!entry.enabled() ? "disabled"
            : entry.impossible() ? "impossible" : entry.guaranteed() ? "guaranteed" : "possible"));
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var view = SetupDashboardModel.get().rosterView(); if (view == null) return;
        int w = Math.min(640, width - 24), x = (width - w) / 2, columns = width >= 640 ? 4 : 2, cell = w / columns;
        for (int i = 0; i < view.archetypes().size(); i++) {
            var summary = view.archetypes().get(i);
            var name = archetypeName(RoleArchetype.valueOf(summary.archetype()));
            int left = x + i % columns * cell, top = 28 + i / columns * archetypeRowHeight();
            var label = archetypeRowHeight() == 22 ? name.copy().append(" " + SetupDashboardModel.get().count(RoleArchetype.valueOf(summary.archetype()))) : name;
            graphics.text(font, font.substrByWidth(label, Math.max(1, cell - 44)).getString(), left, top, 0xFFFFFFFF, false);
            var slots = Component.translatable("screen.veiled.roster.slots", SetupDashboardModel.get().count(RoleArchetype.valueOf(summary.archetype())));
            var candidates = Component.translatable("screen.veiled.roster.candidates", summary.enabledCandidates());
            if (archetypeRowHeight() == 36) {
                graphics.text(font, slots, left, top + 16, 0xFFFFFFFF, false);
                graphics.text(font, candidates, left, top + 26, 0xFFAAAAAA, false);
            }
            if (mouseX >= left && mouseX < left + cell && mouseY >= top && mouseY < top + archetypeRowHeight())
                graphics.setTooltipForNextFrame(font, name.copy().append("\n").append(slots).append("\n").append(candidates), mouseX, mouseY);
        }
        graphics.text(font, Component.translatable("screen.veiled.roster.slot_total", java.util.Arrays.stream(RoleArchetype.values())
            .mapToInt(SetupDashboardModel.get()::count).sum(), view.playerCount()), x, headerBottom() - 12, 0xFFCCCCCC, false);
        long errors = view.issues().stream().filter(issue -> issue.severity()
            == net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity.ERROR).count();
        long warnings = view.issues().stream().filter(issue -> issue.severity()
            == net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity.WARNING).count();
        Component status = errors > 0 ? Component.translatable("screen.veiled.setup.error_count", errors)
            : warnings > 0 ? Component.translatable("screen.veiled.setup.warning_count", warnings)
            : Component.translatable("screen.veiled.setup.configuration_ready");
        if (showStatus()) graphics.text(font, status, x, height - 72,
            errors > 0 ? 0xFFFF5555 : warnings > 0 ? 0xFFFFFF55 : 0xFF55FF55, false);
    }
    private void changeArchetypeCount(RosterSetupView view, RoleArchetype target, int delta) {
        int[] counts = java.util.Arrays.stream(RoleArchetype.values()).mapToInt(SetupDashboardModel.get()::count).toArray();
        counts[target.ordinal()] += delta;
        if (java.util.Arrays.stream(counts).anyMatch(count -> count < 0)) return;
        net.methanium.veiled.client.setup.ClientSetupOperations.send(new SetRosterCountsPayload(counts[RoleArchetype.VILLAGER.ordinal()], counts[RoleArchetype.BURDENER.ordinal()],
            counts[RoleArchetype.ACCOMPLICE.ordinal()], counts[RoleArchetype.INSTIGATOR.ordinal()], counts[RoleArchetype.NEUTRAL.ordinal()]));
    }
}
