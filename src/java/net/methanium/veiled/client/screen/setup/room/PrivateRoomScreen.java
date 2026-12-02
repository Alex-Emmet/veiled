package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.setup.dashboard.SetupConfirmScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.MatchSetupIssueText;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.LocalBookAndLetterScreen;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.setup.settings.GameSettingsPage;
import net.methanium.veiled.client.screen.setup.room.RoomRoute.Section;

import net.methanium.veiled.client.screen.setup.roster.RosterSetupPage;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.List;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.hosting.*;
import net.methanium.veiled.client.voice.RoomVoiceStrip;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PrivateRoomScreen extends Screen implements VeiledScreenInputPolicy, LiveVeiledScreen {
    private SetupDashboardModel model = SetupDashboardModel.get();
    private RoomUiState state;
    private RoomLayout layout;
    private HostInvitePanel invite;
    private RoomVoiceStrip voice;
    private Button readyControl;

    void readyControl(Button button) { readyControl = button; }
    private Button apply, discard, start, preview, hostControls;
    private long roomRevision = -1;
    private long rosterUpdates = -1;
    private net.methanium.veiled.network.view.setup.room.SetupCapabilities capabilities;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    private final VerticalScrollState settingsScroll = new VerticalScrollState();
    private final java.util.Map<RoomRoute, RoomPage> pages = new java.util.HashMap<>();
    private RoomPage activePage;
    private RoomPage coveredPage;
    private final List<AbstractWidget> coveredWidgets = new java.util.ArrayList<>();
    private UiRect drawerBody;
    private Screen issueWorklist;
    private RoomRoute issueOrigin;
    private net.methanium.veiled.client.hosting.admission.HostAccessModel access;
    private HostController accessOwner;
    private boolean accessRefresh;

    private HostController localAccessOwner() {
        var host = PrivateHosting.host();
        return host != null && HostInvitePanel.isLocalOwner(host)
            && net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter.current(host) != null ? host : null;
    }

    private boolean accessChanged() { return localAccessOwner() != accessOwner; }

    private void updateAccess() {
        var owner = localAccessOwner();
        if (owner == accessOwner) return;
        disposeAccess();
        accessOwner = owner;
        if (owner != null) access = new net.methanium.veiled.client.hosting.admission.HostAccessModel(owner, () -> accessRefresh = true);
    }

    private void disposeAccess() {
        pages.entrySet().removeIf(entry -> {
            if (entry.getKey().section() != Section.ACCESS) return false;
            entry.getValue().close();
            return true;
        });
        if (access != null) access.dispose();
        access = null;
        accessOwner = null;
    }

    void dispose() {
        unmountPages();
        pages.values().forEach(RoomPage::close);
        pages.clear();
        disposeAccess();
        issueWorklist = null;
        issueOrigin = null;
        activePage = null;
    }

    boolean setupContext() {
        return state != null && !state.options() && (state.section() == Section.RULES || state.section() == Section.ROLES
            || state.section() == Section.MAP && capabilities.editSetup() || state.presets());
    }


    public PrivateRoomScreen() { super(Component.translatable("screen.veiled.private_room")); }
    public net.methanium.veiled.debug.client.DiagnosticWorkload workload() {
        if (state != null && state.options()) return net.methanium.veiled.debug.client.DiagnosticWorkload.ROOM_OPTIONS;
        return state != null && state.section() == Section.MAP
            ? net.methanium.veiled.debug.client.DiagnosticWorkload.MAP_CATALOGUE
            : net.methanium.veiled.debug.client.DiagnosticWorkload.OTHER;
    }
    void showBook() {
        if (minecraft.player == null || ClientRoomState.view() == null || !ClientRoomState.view().capabilities().viewReferences()) return;
        minecraft.gui.setScreen(RoomNavigation.referenceChild(this, LocalBookAndLetterScreen.waitingRoom(minecraft.player, this)));
    }
    public void showMaps() { select(Section.MAP); }
    public void showIssue(Screen worklist, net.methanium.veiled.network.view.setup.room.MatchSetupIssueView issue) {
        if (state == null || !capabilities.editSetup()) return;
        var origin = state.route;
        switch (issue.destination()) {
            case PARTICIPANTS -> select(Section.LOBBY);
            case MAP_SELECTION -> select(Section.MAP);
            case PRESET_SELECTION -> navigate(new RoomRoute.Presets());
            case ROLES -> select(Section.ROLES);
            case GAME_SETTING -> navigate(new RoomRoute.Setting(issue.path(), state.route));
            default -> { return; }
        }
        issueWorklist = worklist == this ? null : worklist;
        issueOrigin = origin;
    }
    void openTerm(String id) { RoomNavigation.openTerm(this, id); }
    void showResult() { net.methanium.veiled.client.recap.ClientMatchRecapStore.openLast(); }
    private void select(Section section) {
        issueWorklist = null;
        issueOrigin = null;
        navigate(new RoomRoute.Page(section));
    }

    private void navigate(RoomRoute route) {
        if (state == null || state.route.equals(route)) return;
        rememberFocus();
        rememberLobbyAnchor();
        unmountPages();
        activePage = null;
        setDragging(false);
        setFocused(null);
        state.route = route;
        scroll.reset();
        if (width > 0) {
            rebuildWidgets();
            if (isLobby()) {
                restoreLobbyAnchor(ClientRoomState.view());
                rebuildWidgets();
            }
        }
    }

    private void rememberFocus() {
        if (getFocused() instanceof EditBox field && children().contains(field)) state.remember(field);
    }

    private void restoreFocus() {
        var field = state.focusedField();
        if (field != null && field.visible && children().contains(field)) setFocused(field);
    }

    @Override protected void rebuildWidgets() {
        if (state != null) rememberFocus();
        super.rebuildWidgets();
        if (state != null) restoreFocus();
    }

    private boolean isLobby() {
        return state.route instanceof RoomRoute.Page page && page.section() == Section.LOBBY;
    }

    @Override protected void init() {
        var room = ClientRoomState.view();
        if (room == null) return;
        var owner = new RoomUiState.Owner(ClientRoomSession.token(), room.roomEpoch());
        var currentModel = SetupDashboardModel.get();
        if (state == null || !state.owner.equals(owner) || model != currentModel) {
            dispose();
            state = new RoomUiState(owner);
            model = currentModel;
        }
        capabilities = room.capabilities();
        updateAccess();
        if (!allowed(state.route)) {
            if (activePage != null) activePage.unmount();
            activePage = null;
            state.route = new RoomRoute.Page(Section.LOBBY);
        }
        int utilityRows = utilityRows();
        var sections = java.util.Arrays.stream(Section.values())
            .filter(section -> allowed(new RoomRoute.Page(section))).toList();
        int railWidth = sections.stream().mapToInt(section -> font.width(sectionLabel(section))).max().orElse(0) + 24;
        if (width - railWidth < 540 || height < 280) railWidth = 0;
        layout = RoomLayout.measure(width, height, false, utilityRows, !state.options(), railWidth);
        invite = HostInvitePanel.forLocalOwner(invite);
        if (invite != null && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 16 && width >= 80) {
            invite.measure(font, width, HostInvitePanel.COMPACT_HEIGHT);
            invite.init(font, 0, 16, this::addRenderableWidget);
        }
        attachNavigation(sections);
        attachUtilities();
        unmountPages();
        activePage = pageFor(state.route);
        if (state.route instanceof RoomRoute.Admissions) {
            drawerBody = layout.body();
        } else if (activePage != null) {
            activePage.mount(new RoomPageHost(this, this::addRenderableWidget, this::removeWidget, layout.body()));
        } else if (state.options()) {
            settingsBody();
        } else {
            body(room);
        }
        apply = null; discard = null; start = null; preview = null;
        int part = Math.max(1, width / 4);
        if (!state.options()) {
        apply = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.apply"), ignored -> {
            if (ClientSetupOperations.awaitingAcknowledgment()) ClientSetupOperations.retry(); else model.apply();
        }).bounds(0, layout.actions().top(), part, 20).build());
        discard = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard.discard"), ignored -> model.discard())
            .bounds(part, layout.actions().top(), part, 20).build());
        start = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup.start"), ignored -> start())
            .bounds(part * 3, layout.actions().top(), part, 20).build());
        preview = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard.public_preview"), ignored -> {
            var draftPreview = model.preview();
            var document = ClientBookReferenceState.documentForMatch(null);
            if (model.dirty() && draftPreview != null && draftPreview.book() != null)
                minecraft.gui.setScreen(RoomNavigation.setupChild(this, RoomScreenAccess.preview(this, draftPreview)));
            else if (!model.dirty() && document != null)
                minecraft.gui.setScreen(RoomNavigation.referenceChild(this, RoomScreenAccess.preview(this, document)));
        }).bounds(part * 2, layout.actions().top(), part, 20).build());

        }
        voice = RoomVoiceStrip.add(this, width, layout.voice().top(), this::addRenderableWidget);
        if (apply != null) updateActions();
        if (state.route instanceof RoomRoute.Admissions admissions) mountDrawer(admissions);
    }

    private void mountDrawer(RoomRoute.Admissions route) {
        var chrome = children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).toList();
        chrome.forEach(this::removeWidget);
        coveredWidgets.addAll(chrome);
        coveredPage = pageFor(route.origin());
        if (coveredPage != null) coveredPage.mount(new RoomPageHost(this, coveredWidgets::add, coveredWidgets::remove, layout.body()));

        var body = layout.body();
        int left = body.left() + body.width() / 4;
        drawerBody = new UiRect(left, body.top() + 24, body.right(), body.bottom());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(left, body.top(), body.right() - left, 20).build());
        activePage.mount(new RoomPageHost(this, this::addRenderableWidget, this::removeWidget, drawerBody));
    }

    private void unmountPages() {
        if (activePage != null) activePage.unmount();
        if (coveredPage != null) coveredPage.unmount();
        coveredPage = null;
        coveredWidgets.clear();
        drawerBody = null;
    }

    private boolean allowed(RoomRoute route) {
        return switch (route) {
            case RoomRoute.Options options -> allowed(options.origin());
            case RoomRoute.Presets ignored -> capabilities.editSetup();
            case RoomRoute.Setting ignored -> capabilities.editSetup();
            case RoomRoute.Admissions ignored -> access != null;
            case RoomRoute.Page page -> switch (page.section()) {
                case LOBBY -> true;
                case MAP -> capabilities.viewReferences() || capabilities.editSetup();
                case ROLES, RULES -> capabilities.editSetup();
                case ACCESS -> access != null;
            };
        };
    }

    private RoomPage pageFor(RoomRoute route) {
        if (route instanceof RoomRoute.Options || route instanceof RoomRoute.Presets) return null;
        return pages.computeIfAbsent(route, key -> switch (key) {
            case RoomRoute.Options ignored -> null;
            case RoomRoute.Presets ignored -> null;
            case RoomRoute.Setting setting -> settingsFor(setting.id());
            case RoomRoute.Admissions ignored -> new net.methanium.veiled.client.hosting.admission.PendingAdmissionsDrawer(access);
            case RoomRoute.Page page -> switch (page.section()) {
                case LOBBY -> null;
                case ROLES -> new RosterSetupPage();
                case RULES -> new GameSettingsPage();
                case MAP -> capabilities.editSetup() ? new HostCataloguePage() : null;
                case ACCESS -> new HostAccessPage(access);
            };
        });
    }

    private static GameSettingsPage settingsFor(String settingId) {
        var setting = net.methanium.veiled.config.settings.GameSettingCatalog.require(settingId);
        return setting.ownerRoleId().map(role -> new GameSettingsPage(role, settingId))
            .orElseGet(() -> new GameSettingsPage(setting.section(), settingId));
    }

    private void attachNavigation(List<Section> sections) {
        var navigation = layout.navigation();
        if (layout.body().left() == 0) {
            var selector = new net.methanium.veiled.client.screen.widgets.CyclingControl<>(sections, state::section,
                section -> Component.translatable("screen.veiled.room.section", sectionLabel(section)), this::select,
                new net.methanium.veiled.client.screen.widgets.UiRect(0, navigation.top(), width, navigation.top() + 20));
            addRenderableWidget(selector.widget()).active = sections.size() > 1;
            return;
        }
        for (int i = 0; i < sections.size(); i++) {
            var section = sections.get(i);
            int y = navigation.top() + i * 24;
            var route = new RoomRoute.Page(section);
            addRenderableWidget(Button.builder(sectionLabel(section), ignored -> navigate(route))
                .bounds(navigation.left(), y, navigation.width() - 4, 20).build()).active = !route.equals(state.route);
        }
    }

    private static Component sectionLabel(Section section) {
        return Component.translatable(switch (section) {
            case LOBBY -> "screen.veiled.dashboard.players";
            case MAP -> "screen.veiled.dashboard.map";
            case ROLES -> "screen.veiled.dashboard.roles";
            case RULES -> "screen.veiled.dashboard.rules";
            case ACCESS -> "screen.veiled.room.access";
        });
    }

    private Component[] utilityLabels() {
        return capabilities.manageSharing()
            ? new Component[] { Component.translatable("options.title"), Component.translatable("screen.veiled.room.chat"),
                Component.translatable("hosting.veiled.access.requests"), Component.translatable("screen.veiled.room.stop_hosting") }
            : new Component[] { Component.translatable("options.title"), Component.translatable("screen.veiled.room.chat"),
                Component.translatable("screen.veiled.room.exit") };
    }
    private int utilityRows() {
        int rows = 1, x = 0;
        for (var label : utilityLabels()) {
            int w = Math.min(Math.max(1, width), font.width(label) + 24);
            if (x > 0 && x + w > width) { rows++; x = 0; }
            x += w;
        }
        return rows;
    }
    private void attachUtilities() {
        var labels = utilityLabels();
        int x = 0, y = layout.utilities().top();
        hostControls = null;
        for (int i = 0; i < labels.length; i++) {
            int w = Math.min(Math.max(1, width), font.width(labels[i]) + 24);
            if (x > 0 && x + w > width) { x = 0; y += 24; }
            int action = i;
            var button = addRenderableWidget(Button.builder(labels[i], ignored -> {
                if (action == 0) { if (!state.options()) navigate(new RoomRoute.Options(state.route)); }
                else if (action == 1) RoomSettingsNavigation.chat(this);
                else if (capabilities.manageSharing() && action == 2) {
                    var room = ClientRoomState.view();
                    if (room != null && access != null && !(state.route instanceof RoomRoute.Admissions))
                        navigate(new RoomRoute.Admissions(state.route));
                } else RoomExitActions.open(this);
            }).bounds(x, y, w, 20).build());
            if (capabilities.manageSharing() && i == 2) hostControls = button;
            x += w;
        }
    }
    private void settingsBody() {
        int x = layout.body().left() + 8, w = Math.max(1, layout.body().width() - 16), y = layout.body().top() + 4 - settingsScroll.offset();
        String[] keys = { "options.sounds", "options.accessibility.title", "options.controls", "onboarding.veiled.settings" };
        var destinations = RoomSettingsNavigation.Destination.values();
        for (int i = 0; i < keys.length; i++) {
            var destination = destinations[i];
            bodyButton(Component.translatable(keys[i]), x, y, w, () -> RoomSettingsNavigation.open(this, destination));
            y += 24;
        }
        contentHeight = keys.length * 24;
        settingsScroll.clamp(contentHeight, layout.body().height());
    }
    void openPresets() { navigate(new RoomRoute.Presets()); }
    void showLobby() { select(Section.LOBBY); }

    private void body(net.methanium.veiled.network.view.setup.room.RoomView room) {
        contentHeight = new RoomLobbyContent(this, layout.body(), this::addRenderableWidget)
            .mount(room, state.section() == Section.MAP, state.presets(), scroll.offset());
        scroll.clamp(contentHeight, layout.body().height());
    }

    int rosterOffset() {
        var room = ClientRoomState.view();
        if (room == null) return 0;
        var limit = net.methanium.veiled.network.codec.setup.RoomProtocolLimits.lastPageOffset(room.roster().size());
        state.rosterOffset = Math.min(state.rosterOffset, limit);
        return state.rosterOffset;
    }

    java.util.List<RoomPlayerView> rosterRows() {
        return ClientRoomState.rosterRows(rosterOffset(), net.methanium.veiled.network.codec.setup.RoomProtocolLimits.ROSTER_PAGE_SIZE);
    }

    void moveRosterPage(int direction) {
        int step = net.methanium.veiled.network.codec.setup.RoomProtocolLimits.ROSTER_PAGE_SIZE;
        state.rosterOffset = (int) Math.clamp((long) rosterOffset() + direction * step, 0, Integer.MAX_VALUE);
        state.lobbyAnchor = null;
        scroll.reset();
        rebuildWidgets();
    }

    private Button bodyButton(Component text, int x, int y, int w, Runnable action) {
        var button = addRenderableWidget(Button.builder(text, ignored -> action.run()).bounds(x, y, w, 20).build());
        button.visible = y >= layout.body().top() && y + 20 <= layout.body().bottom();
        return button;
    }
    private void start() {
        var room = ClientRoomState.view();
        if (room == null) return;
        var review = RoomStartReview.message(room);
        if (review != null && !model.startPending()) minecraft.gui.setScreen(new SetupConfirmScreen(this, review, () -> model.start(room)));
        else model.start(room);
    }
    private void updateActions() {
        var snapshot = ClientSetupSnapshotState.available();
        apply.visible = capabilities.editSetup() && (model.dirty() || ClientSetupOperations.awaitingAcknowledgment());
        discard.visible = capabilities.editSetup() && model.dirty();
        start.visible = capabilities.startMatch() && isLobby() && (!model.dirty() || model.startPending());
        preview.visible = capabilities.viewReferences() && (isLobby() || state.section() == Section.RULES);
        var draftPreview = model.preview();
        preview.active = model.dirty() ? draftPreview != null && draftPreview.book() != null
            : ClientBookReferenceState.documentForMatch(null) != null;
        if (getFocused() instanceof Button button && !button.visible) setFocused(null);
        apply.active = ClientSetupOperations.awaitingAcknowledgment() || model.canApply();
        apply.setMessage(Component.translatable(ClientSetupOperations.awaitingAcknowledgment() ? "screen.veiled.setup.retry_apply" : "screen.veiled.game_settings.apply"));
        discard.active = model.dirty() && !model.busy();
        start.active = capabilities.startMatch() && snapshot != null && (model.startPending() || ClientSetupSnapshotState.revisionsCurrent() && snapshot.matchSetup().ready() && !model.dirty() && !model.busy());
        Component blocked = model.startBlock(snapshot);
        if (blocked == null) blocked = ClientRoomState.view().startStatus().issues().stream().findFirst()
            .map(net.methanium.veiled.client.screen.setup.dashboard.MatchSetupIssueText::message)
            .orElse(Component.translatable("error.veiled.match.start_blocked"));
        start.setTooltip(start.active ? null : net.minecraft.client.gui.components.Tooltip.create(blocked));
        start.setMessage(Component.translatable(model.startPending() ? "screen.veiled.setup.retry_start" : "screen.veiled.match_setup.start"));
    }
    @Override public void tick() {
        var room = ClientRoomState.view();
        if (room == null) return;
        if (state == null) { rebuildWidgets(); return; }
        var next = HostInvitePanel.forLocalOwner(invite);
        boolean rebuild = next != invite || !room.capabilities().equals(capabilities)
            || activePage == null && roomRevision != room.roomRevision()
            || isLobby() && rosterUpdates != ClientRoomState.rosterUpdates() || accessChanged();
        if (isLobby()) rosterRows();
        rosterUpdates = ClientRoomState.rosterUpdates();
        invite = next; roomRevision = room.roomRevision();
        if (invite != null && layout != null && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 16 && width >= 80) invite.tick(font);
        if (rebuild) {
            if (!state.options()) restoreLobbyAnchor(room);
            rebuildWidgets();
        }
        if (activePage != null) {
            if (accessRefresh && state.section() == Section.ACCESS) activePage.refresh();
            activePage.tick();
        }
        accessRefresh = false;
        if (voice != null) voice.tick();
        if (hostControls != null) {
            var summary = net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter.current(PrivateHosting.host());
            hostControls.active = summary != null;
            int count = summary == null ? 0 : summary.requests().size();
            hostControls.setMessage(Component.translatable(count == 0 ? "hosting.veiled.access.requests" : "hosting.veiled.pending_requests", count));
        }
        if (apply != null) updateActions();
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) { g.fill(0, 0, width, height, 0xB0161B22); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (layout == null) return;
        if (invite != null && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 16 && width >= 80) invite.extract(g, font);
        g.centeredText(font, title, width / 2, 3, 0xFFFFFFFF);
        var setupPhase = ClientSetupOperations.phase();
        Component status = setupPhase == ClientSetupOperations.Phase.WAITING_FOR_ACKNOWLEDGEMENT
            ? Component.translatable("screen.veiled.setup.operation_pending")
            : setupPhase == ClientSetupOperations.Phase.WAITING_FOR_SNAPSHOT || !ClientSetupSnapshotState.revisionsCurrent()
            ? (net.methanium.veiled.client.setup.ClientSetupRecovery.error() == null
                ? Component.translatable("screen.veiled.setup.synchronizing")
                : net.methanium.veiled.client.setup.ClientSetupRecovery.error().copy().append(" · ").append(Component.translatable("screen.veiled.setup.retrying")))
            : model.error() != null ? model.error() : ClientHostedMapSelection.get().busy() || model.busy() ? Component.translatable("screen.veiled.setup.operation_pending")
            : model.dirty() ? Component.translatable("screen.veiled.setup.unsaved_changes").append(" · ").append(model.changedAreas()) : Component.translatable("screen.veiled.setup.configuration_ready");
        if (state.section() == Section.MAP && !model.dirty() && setupPhase == ClientSetupOperations.Phase.IDLE
                && ClientSetupSnapshotState.revisionsCurrent()) {
            var host = PrivateHosting.host();
            var advertisement = host == null ? null : host.committedAdvertisement();
            if (advertisement != null) status = Component.literal(advertisement.displayName());

        }
        if (ClientRoomState.readyPending()) status = Component.translatable("screen.veiled.room.readiness.acknowledging");
        else if (ClientRoomState.readyFeedback() != null)
            status = Component.translatable("screen.veiled.room.ready_result." + ClientRoomState.readyFeedback().status().name().toLowerCase(java.util.Locale.ROOT));
        else if (ClientRoomState.readyContextChange() != null) status = Component.translatable(ClientRoomState.readyContextChange());
        else if (ClientHostedMapProgress.active()) status = ClientHostedMapProgress.label();
        else if (!ClientHostedMapSelection.get().diagnostic().isEmpty())
            status = Component.translatable(ClientHostedMapSelection.get().diagnostic());
        else if (ClientHostedMapSelection.get().awaitingResult())
            status = Component.translatable("hosting.veiled.selecting").append(" · ").append(ClientHostedMapSelection.get().intendedSelection().mapId());
        else if (ClientHostedMapSelection.get().result() != null && !ClientHostedMapSelection.get().result().errorKey().isEmpty())
            status = Component.translatable(ClientHostedMapSelection.get().result().errorKey());
        g.text(font, font.plainSubstrByWidth(status.getString(), Math.max(1, width - 16)), 8, layout.status().top() + 2, 0xFFFFFF77, false);
        if (drawerBody != null) {
            for (var widget : coveredWidgets) widget.extractRenderState(g, -1, -1, delta);
            if (coveredPage != null) coveredPage.extractContent(g, -1, -1);
            g.fill(drawerBody.left(), layout.body().top(), drawerBody.right(), drawerBody.bottom(), 0xFF222830);
        }
        super.extractRenderState(g, x, y, delta);
        if (activePage != null) activePage.extractContent(g, x, y);
        var room = ClientRoomState.view();
        if (room != null && drawerBody == null) {
            if (readyControl != null && readyControl.visible && children().contains(readyControl))
                net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(this, "room.readiness", room.readyToken());
            if (start != null && start.visible && !start.active && !room.startStatus().issues().isEmpty()
                    && net.methanium.veiled.client.onboarding.OnboardingActionConcepts.tooltipVisible(start))
                net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(this, "room.start_blocker", room.startStatus().issues());
            if (invite != null && room.capabilities().manageSharing() && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 16
                    && width >= 80)
                net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(this, "host.sharing", room.roomEpoch());
            if (voice != null) voice.tutorialVisible(this);
        }
    }
    private int lobbyPlayersTop(net.methanium.veiled.network.view.setup.room.RoomView room) {
        boolean hasReadyControl = !capabilities.manageSharing() && minecraft.player != null
            && room.player(minecraft.player.getUUID()) != null;
        int pageControls = room.roster().size() > net.methanium.veiled.network.codec.setup.RoomProtocolLimits.ROSTER_PAGE_SIZE ? 24 : 0;
        return (hasReadyControl ? 28 : 4) + pageControls;
    }
    private void rememberLobbyAnchor() {
        var room = ClientRoomState.view();
        if (!isLobby() || room == null) return;
        var rows = rosterRows();
        int top = lobbyPlayersTop(room);
        int width = Math.max(1, layout.body().width() - 16);
        for (int i = 0; i < rows.size(); i++) {
            var player = rows.get(i);
            int next = top + RoomPlayerRows.rowHeight(font, player, room.stage(), room.mode(), width);
            if (scroll.offset() < next || i + 1 == rows.size()) {
                state.lobbyAnchor = new RoomUiState.Anchor(player.playerId().toString(), scroll.offset() - top);
                return;
            }
            top = next;
        }
    }
    private void restoreLobbyAnchor(net.methanium.veiled.network.view.setup.room.RoomView room) {
        if (state == null || !isLobby() || room == null) return;
        var anchor = state.lobbyAnchor;
        if (anchor == null) return;
        int top = lobbyPlayersTop(room);
        int width = Math.max(1, layout.body().width() - 16);
        for (var player : rosterRows()) {
            if (player.playerId().toString().equals(anchor.rowKey())) {
                scroll.scrollTo(top + anchor.offsetInRow(), Integer.MAX_VALUE, layout.body().height());
                return;
            }
            top += RoomPlayerRows.rowHeight(font, player, room.stage(), room.mode(), width);
        }
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        if (drawerBody != null) {
            if (drawerBody.contains(x, y)) activePage.scroll(v);
            return true;
        }
        if (layout != null && layout.body().contains(x, y)) {
            if (activePage != null) return activePage.scroll(v);
            var activeScroll = state.options() ? settingsScroll : scroll;
            if (activeScroll.scroll(v, contentHeight, layout.body().height())) {
                rememberLobbyAnchor();
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseScrolled(x, y, h, v);
    }

    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        var previous = state == null ? null : state.route;
        boolean handled = super.mouseClicked(event, doubleClick);
        if (state != null && previous != state.route) {
            if (!children().contains(getFocused())) setFocused(null);
            restoreFocus();
        }
        return handled;
    }

    RoomLayout layout() { return layout; }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (activePage != null) {
            if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP && activePage.scroll(1)) return true;
            if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN && activePage.scroll(-1)) return true;
        }
        return super.keyPressed(event);
    }
    @Override public void removed() { unmountPages(); }

    @Override public void onClose() {
        if (state == null) return;
        if (issueWorklist != null && capabilities.editSetup()
                && !(state.route instanceof RoomRoute.Options || state.route instanceof RoomRoute.Admissions)) {
            var worklist = issueWorklist;
            issueWorklist = null;
            navigate(issueOrigin);
            issueOrigin = null;
            minecraft.gui.setScreen(RoomNavigation.setupChild(this, worklist));
            return;
        }
        switch (state.route) {
            case RoomRoute.Options options -> navigate(options.origin());
            case RoomRoute.Setting setting -> navigate(setting.origin());
            case RoomRoute.Admissions admissions -> navigate(admissions.origin());
            case RoomRoute.Page page when page.section() == Section.LOBBY -> { }
            default -> select(Section.LOBBY);
        }
    }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void refreshFromView() {
        if (activePage != null) activePage.refresh();
        else if (width > 0) rebuildWidgets();
    }
}
