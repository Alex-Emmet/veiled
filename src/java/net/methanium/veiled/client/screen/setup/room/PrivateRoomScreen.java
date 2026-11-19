package net.methanium.veiled.client.screen.setup.room;
import net.methanium.veiled.client.screen.setup.dashboard.SetupConfirmScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.MatchSetupIssueText;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.LocalBookAndLetterScreen;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.setup.settings.GameSettingListScreen;
import net.methanium.veiled.client.screen.setup.settings.GameSettingText;
import net.methanium.veiled.client.screen.setup.settings.SetupGameSettingsScreen;

import net.methanium.veiled.client.screen.setup.roster.RosterSetupScreen;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.hosting.*;
import net.methanium.veiled.client.voice.RoomVoiceStrip;
import net.methanium.veiled.network.payload.setup.room.SetLobbyParticipantStatePayload;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PrivateRoomScreen extends Screen implements VeiledScreenInputPolicy, LiveVeiledScreen {
    private SetupDashboardModel model = SetupDashboardModel.get();
    private RoomUiState state;
    private RoomLayout layout;
    private HostInvitePanel invite;
    private RoomVoiceStrip voice;
    private Button apply, discard, start, hostControls;
    private long roomRevision = -1;
    private net.methanium.veiled.network.view.setup.room.SetupCapabilities capabilities;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    private RoomPanelViewport viewport;
    private RoomEditorPanel editorPanel;
    private Screen editor;
    private final java.util.EnumMap<RoomUiState.Section, RoomEditorPanel> editors = new java.util.EnumMap<>(RoomUiState.Section.class);
    private final java.util.EnumMap<RoomUiState.Section, Screen> editorScreens = new java.util.EnumMap<>(RoomUiState.Section.class);
    private boolean editorRefreshPending;
    private String highlightedSetting;
    private net.methanium.veiled.config.settings.GameSettingSection highlightedSection;

    public PrivateRoomScreen() { super(Component.translatable("screen.veiled.private_room")); }
    public net.methanium.veiled.debug.client.DiagnosticWorkload workload() {
        return state != null && state.section == RoomUiState.Section.MAP
            ? net.methanium.veiled.debug.client.DiagnosticWorkload.MAP_CATALOGUE
            : net.methanium.veiled.debug.client.DiagnosticWorkload.OTHER;
    }
    void showBook() {
        if (minecraft.player == null || ClientRoomState.view() == null || !ClientRoomState.view().capabilities().viewReferences()) return;
        minecraft.gui.setScreen(RoomNavigation.referenceChild(this, LocalBookAndLetterScreen.waitingRoom(minecraft.player, this)));
    }
    public void showMaps() { select(RoomUiState.Section.MAP); }
    public void showIssue(net.methanium.veiled.network.view.setup.room.MatchSetupIssueView issue) {
        switch (issue.destination()) {
            case PARTICIPANTS -> select(RoomUiState.Section.LOBBY);
            case MAP_SELECTION -> select(RoomUiState.Section.MAP);
            case ROLES -> select(RoomUiState.Section.ROLES);
            case GAME_SETTING -> {
                var definition = net.methanium.veiled.config.settings.GameSettingCatalog.require(issue.path());
                highlightedSetting = issue.path(); highlightedSection = definition.section();
                editors.remove(RoomUiState.Section.RULES); editorScreens.remove(RoomUiState.Section.RULES);
                if (definition.ownerRoleId().isPresent()) {
                    String roleId = definition.ownerRoleId().orElseThrow();
                    var scoped = new GameSettingListScreen(this, Component.translatable("screen.veiled.setup.game_settings"),
                        key -> key.ownerRoleId().filter(roleId::equals).isPresent()).highlight(issue.path());
                    editors.put(RoomUiState.Section.RULES, new RoomEditorPanel(scoped));
                    editorScreens.put(RoomUiState.Section.RULES, scoped);
                    highlightedSetting = null; highlightedSection = null;
                }
                select(RoomUiState.Section.RULES);
            }
            default -> { }
        }
    }
    void openTerm(String id) { RoomNavigation.openTerm(editor == null ? this : editor, id); }
    void showResult() { net.methanium.veiled.client.recap.ClientMatchRecapStore.openLast(); }
    private void select(RoomUiState.Section section) {
        if (state == null) return;
        if (editor != null && editor.getFocused() instanceof net.minecraft.client.gui.components.EditBox field) {
            var page = state.page(state.section);
            page.focusedField = field;
            page.cursor = field.getCursorPosition();
            String selected = field.getHighlighted();
            page.selection = field.getValue().substring(page.cursor).startsWith(selected)
                ? page.cursor + selected.length() : page.cursor - selected.length();
            page.query = field.getValue();
        }
        state.section = section;
        if (section == RoomUiState.Section.LOBBY) state.presets = false;
        editorPanel = editors.get(section); editor = editorScreens.get(section); viewport = null;
        scroll.reset();
        if (width > 0) rebuildWidgets();
    }
    @Override protected void init() {
        var room = ClientRoomState.view();
        if (room == null) return;
        var owner = new RoomUiState.Owner(ClientRoomSession.token(), room.roomEpoch());
        if (state == null || !state.owner.equals(owner)) {
            state = new RoomUiState(owner);
            editors.clear(); editorScreens.clear(); editorPanel = null; editor = null;
        }
        if (model != SetupDashboardModel.get()) {
            model = SetupDashboardModel.get();
            editors.clear(); editorScreens.clear(); editorPanel = null; editor = null;
        }
        capabilities = room.capabilities();
        if (!capabilities.editSetup()) state.presets = false;
        if (!capabilities.editSetup() && (state.section == RoomUiState.Section.ROLES || state.section == RoomUiState.Section.RULES)) state.section = RoomUiState.Section.LOBBY;
        layout = RoomLayout.measure(width, height, capabilities.manageSharing());
        invite = HostInvitePanel.forLocalOwner(invite);
        if (invite != null && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 16 && width >= 80) {
            invite.measure(font, width, HostInvitePanel.COMPACT_HEIGHT);
            invite.init(font, 0, 16, this::addRenderableWidget);
        }
        int navWidth = Math.max(1, width / 4);
        for (var section : RoomUiState.Section.values()) {
            var button = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard." + switch (section) {
                case LOBBY -> "players"; case MAP -> "map"; case ROLES -> "roles"; case RULES -> "rules";
            }), ignored -> select(section)).bounds(section.ordinal() * navWidth, layout.navigation().top(), navWidth, 20).build());
            button.active = section != state.section && (section != RoomUiState.Section.ROLES && section != RoomUiState.Section.RULES || capabilities.editSetup())
                && (section != RoomUiState.Section.MAP || capabilities.viewReferences());
        }
        viewport = null;
        if (state.section == RoomUiState.Section.ROLES || state.section == RoomUiState.Section.RULES
                || state.section == RoomUiState.Section.MAP && capabilities.editSetup()) {
            if (editorPanel == null) {
                editor = state.section == RoomUiState.Section.ROLES ? new RosterSetupScreen(this)
                    : state.section == RoomUiState.Section.MAP ? new HostCatalogueScreen(this, true).embedded()
                    : highlightedSetting == null ? new SetupGameSettingsScreen(this) : new SetupGameSettingsScreen(this, highlightedSection, highlightedSetting);
                highlightedSetting = null; highlightedSection = null;
                editorPanel = new RoomEditorPanel(editor);
                editors.put(state.section, editorPanel); editorScreens.put(state.section, editor);
            }
            editorPanel.initInBody(layout.body().width(), layout.body().height());
            viewport = new RoomPanelViewport(layout.body(), editorPanel);
            viewport.init(width, height);
            addWidget(viewport);
            if (editor.getFocused() != null) setFocused(viewport);
        } else body(room);
        int part = Math.max(1, width / 4);
        apply = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.apply"), ignored -> {
            if (ClientSetupOperations.awaitingAcknowledgment()) ClientSetupOperations.retry(); else model.apply();
        }).bounds(0, layout.actions().top(), part, 20).build());
        discard = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard.discard"), ignored -> model.discard())
            .bounds(part, layout.actions().top(), part, 20).build());
        start = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup.start"), ignored -> start())
            .bounds(part * 3, layout.actions().top(), part, 20).build());
        hostControls = capabilities.manageSharing() && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 40
            ? addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.controls"), ignored -> PrivateHosting.openControls(this))
                .bounds(8, HostInvitePanel.COMPACT_HEIGHT + 18, Math.max(1, width - 16), 20).build()) : null;
        var preview = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard.public_preview"), ignored -> {
            var draftPreview = model.preview();
            var document = ClientBookReferenceState.documentForMatch(null);
            if (model.dirty() && draftPreview != null && draftPreview.book() != null)
                minecraft.gui.setScreen(RoomNavigation.setupChild(this, RoomScreenAccess.preview(this, draftPreview)));
            else if (!model.dirty() && document != null)
                minecraft.gui.setScreen(RoomNavigation.referenceChild(this, RoomScreenAccess.preview(this, document)));
        }).bounds(part * 2, layout.actions().top(), part, 20).build());
        preview.active = capabilities.viewReferences();
        voice = RoomVoiceStrip.add(this, width, layout.voice().top(), this::addRenderableWidget);
        updateActions();
    }
    private void body(net.methanium.veiled.network.view.setup.room.RoomView room) {
        int y = layout.body().top() + 4 - scroll.offset(), x = 8, w = Math.max(1, width - 16);
        int initial = y;
        if (state.section == RoomUiState.Section.LOBBY && state.presets) {
            bodyButton(Component.translatable("screen.veiled.dashboard.players"), x, y, w,
                () -> { state.presets = false; scroll.reset(); rebuildWidgets(); }); y += 24;
            bodyButton(Component.translatable("screen.veiled.room.undo_preset"), x, y, w, model::undoPreset).active = model.canUndoPreset(); y += 24;
            var snapshot = ClientSetupSnapshotState.available();
            if (snapshot != null) for (var preset : snapshot.matchPresets()) {
                var button = bodyButton(Component.literal(preset.id()), x, y, w, () -> ClientSetupOperations.send(
                    new net.methanium.veiled.network.payload.setup.snapshot.ApplyMatchPresetPayload(preset.id())));
                button.active = capabilities.editSetup() && preset.applicable() && !model.busy();
                var description = Component.translatable("screen.veiled.setup.match_preset_help");
                for (var difference : preset.changes()) description.append("\n")
                    .append(Component.translatable("setting.veiled." + GameSettingText.snakeCase(difference.settingId())))
                    .append(": " + difference.currentValue() + " → " + difference.proposedValue());
                if (!preset.applicable()) description.append("\n").append(Component.translatable(preset.errorKey()));
                button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(description));
                y += 24;
            }
        } else if (state.section == RoomUiState.Section.LOBBY) {
            var own = minecraft.player == null ? null : room.players().stream().filter(p -> p.playerId().equals(minecraft.player.getUUID())).findFirst().orElse(null);
            if (own != null && !capabilities.manageSharing()) {
                var ready = bodyButton(Component.translatable(ClientRoomState.readyPending() ? "screen.veiled.room.retry_ready" : own.ready() ? "screen.veiled.room.not_ready" : "screen.veiled.room.ready"), x, y, w, () -> ClientRoomState.setReady(!own.ready()));
                ready.active = own.included() && own.online() && own.waitingVoice() && room.stage() == RoomStage.WAITING;
                if (!ready.active) ready.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(
                    "screen.veiled.room.readiness." + RoomPlayerStatus.from(own, room.stage()).readiness())));
                y += 24;
            }
            for (var p : room.players()) {
                var label = RoomPlayerRows.label(p, room.stage());
                int labelHeight = RoomPlayerRows.labelHeight(font, p, room.stage(), w);
                var playerRow = addRenderableWidget(new net.minecraft.client.gui.components.MultiLineTextWidget(x + 4, y + 2, label, font)
                    .setMaxWidth(Math.max(1, w - 8)));
                playerRow.visible = y >= layout.body().top() && y + labelHeight <= layout.body().bottom();
                y += labelHeight + 4;
                int choiceWidth = Math.max(1, w / 3);
                for (var choice : net.methanium.veiled.server.connection.JoinState.values()) {
                    int choiceX = x + choice.ordinal() * choiceWidth;
                    var button = bodyButton(Component.translatable("screen.veiled.room.participation." + choice.name().toLowerCase(java.util.Locale.ROOT)),
                        choiceX, y, choiceWidth, () -> {
                            var current = ClientRoomState.view();
                            if (current != null && current.capabilities().editSetup())
                                ClientPlayNetworking.send(new SetLobbyParticipantStatePayload(p.playerId(), choice));
                        });
                    button.active = capabilities.editSetup() && p.state() != choice;
                }
                y += 24;
            }
            var snapshot = ClientSetupSnapshotState.available();
            if (snapshot != null && !snapshot.matchSetup().issues().isEmpty()) {
                bodyButton(Component.translatable("screen.veiled.setup.issues"), x, y, w, () -> minecraft.gui.setScreen(RoomScreenAccess.issues(this))); y += 24;
            }
            if (capabilities.editSetup()) {
                bodyButton(Component.translatable("screen.veiled.dashboard.presets"), x, y, w, () -> {
                    state.presets = true; scroll.reset(); rebuildWidgets();
                }); y += 24;
            }
            bodyButton(Component.translatable("screen.veiled.room.book"), x, y, w, this::showBook).active = capabilities.viewReferences(); y += 24;
            bodyButton(Component.translatable("screen.veiled.room.options"), x, y, w, this::onClose); y += 24;
        } else if (state.section == RoomUiState.Section.MAP) {
            bodyButton(Component.translatable("screen.veiled.dashboard.select_or_update_map"), x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.setupChild(this, new HostCatalogueScreen(this, true)))).active = capabilities.editSetup() && !model.busy(); y += 24;
            bodyButton(Component.translatable("screen.veiled.dashboard.browse_cartography"), x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.referenceChild(this, new PublishedCartographyScreen(this)))); y += 24;
        } else if (state.section == RoomUiState.Section.ROLES) {
            bodyButton(Component.translatable("screen.veiled.setup.edit_roles"), x, y, w, () -> minecraft.gui.setScreen(new RosterSetupScreen(this))); y += 24;
        } else {
            bodyButton(Component.translatable("screen.veiled.setup.game_settings"), x, y, w, () -> minecraft.gui.setScreen(new SetupGameSettingsScreen(this))); y += 24;
            var document = ClientBookReferenceState.documentForMatch(null);
            bodyButton(Component.translatable("screen.veiled.dashboard.public_preview"), x, y, w, () -> minecraft.gui.setScreen(model.dirty() ? RoomScreenAccess.preview(this, model.preview()) : RoomScreenAccess.preview(this, document))).active = model.dirty() ? model.preview() != null && model.preview().book() != null : document != null; y += 24;
        }
        contentHeight = y - initial;
        scroll.clamp(contentHeight, layout.body().height());
    }
    private Button bodyButton(Component text, int x, int y, int w, Runnable action) {
        var button = addRenderableWidget(Button.builder(text, ignored -> action.run()).bounds(x, y, w, 20).build());
        button.visible = y >= layout.body().top() && y + 20 <= layout.body().bottom();
        return button;
    }
    private void start() {
        var room = ClientRoomState.view();
        if (room == null) return;
        var unready = room.players().stream().filter(p -> p.included() && p.online() && !p.ready()).map(RoomPlayerView::name).toList();
        var offline = room.players().stream().filter(p -> p.included() && !p.online()).map(RoomPlayerView::name).toList();
        if ((!unready.isEmpty() || !offline.isEmpty()) && !model.startPending()) minecraft.gui.setScreen(new SetupConfirmScreen(this,
            Component.translatable("screen.veiled.room.start_review", unready.isEmpty() ? Component.translatable("command.veiled.none") : Component.literal(String.join(", ", unready)), offline.isEmpty() ? Component.translatable("command.veiled.none") : Component.literal(String.join(", ", offline))), () -> model.start(room)));
        else model.start(room);
    }
    private void updateActions() {
        var snapshot = ClientSetupSnapshotState.available();
        apply.active = ClientSetupOperations.awaitingAcknowledgment() || model.canApply();
        apply.setMessage(Component.translatable(ClientSetupOperations.awaitingAcknowledgment() ? "screen.veiled.setup.retry_apply" : "screen.veiled.game_settings.apply"));
        discard.active = model.dirty() && !model.busy();
        start.active = capabilities.startMatch() && snapshot != null && (model.startPending() || ClientSetupSnapshotState.revisionsCurrent() && snapshot.matchSetup().ready() && !model.dirty() && !model.busy());
        Component blocked = model.startBlock(snapshot);
        if (blocked == null) blocked = ClientRoomState.view().startStatus().reasonKeys().stream().findFirst()
            .map(Component::translatable).orElse(Component.translatable("error.veiled.match.start_blocked"));
        start.setTooltip(start.active ? null : net.minecraft.client.gui.components.Tooltip.create(blocked));
        start.setMessage(Component.translatable(model.startPending() ? "screen.veiled.setup.retry_start" : "screen.veiled.match_setup.start"));
    }
    @Override public void tick() {
        var room = ClientRoomState.view();
        if (room == null) return;
        var next = HostInvitePanel.forLocalOwner(invite);
        boolean rebuild = next != invite || !room.capabilities().equals(capabilities)
            || editorPanel == null && roomRevision != room.roomRevision();
        invite = next; roomRevision = room.roomRevision();
        if (invite != null && layout != null && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 16 && width >= 80) invite.tick(font);
        if (rebuild) {
            restoreLobbyAnchor(room);
            rebuildWidgets();
        }
        if (editorPanel != null) {
            if (editorRefreshPending && !RoomNavigation.editingText(editor) && editor instanceof LiveVeiledScreen live) {
                live.refreshFromView();
                editorRefreshPending = false;
            }
            editorPanel.tick();
        }
        if (voice != null) voice.tick();
        if (hostControls != null) {
            var summary = net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter.current(PrivateHosting.host());
            hostControls.active = summary != null;
            int count = summary == null ? 0 : summary.requests().size();
            hostControls.setMessage(Component.translatable(count == 0 ? "hosting.veiled.controls" : "hosting.veiled.pending_requests", count));
        }
        if (apply != null) updateActions();
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) { g.fill(0, 0, width, height, 0xB0161B22); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (layout == null) return;
        if (invite != null && layout.header().height() >= HostInvitePanel.COMPACT_HEIGHT + 16 && width >= 80) invite.extract(g, font);
        var localHost = PrivateHosting.host();
        var code = localHost == null ? null : localHost.code();
        if (code != null && capabilities.manageSharing()) {
            var heading = Component.translatable("hosting.veiled.invite.code_value", code.value())
                .withStyle(net.minecraft.ChatFormatting.BOLD, net.minecraft.ChatFormatting.GOLD);
            g.text(font, heading, (width - font.width(heading)) / 2, 3, 0xFFFFCC55, true);
        }
        if (editorPanel != null && viewport != null) {
            g.pose().pushMatrix();
            g.pose().translate(layout.body().left(), layout.body().top());
            editorPanel.extractRenderState(g, x - layout.body().left(), y - layout.body().top(), delta);
            g.pose().popMatrix();
        }
        Component status = model.error() != null ? model.error() : ClientHostedMapSelection.busy() || model.busy() ? Component.translatable("screen.veiled.setup.operation_pending")
            : model.dirty() ? Component.translatable("screen.veiled.setup.unsaved_changes").append(" · ").append(model.changedAreas()) : Component.translatable("screen.veiled.setup.configuration_ready");
        if (state.section == RoomUiState.Section.MAP) {
            var host = PrivateHosting.host();
            var advertisement = host == null ? null : host.committedAdvertisement();
            if (advertisement != null) status = Component.literal(advertisement.displayName());

        }
        if (ClientRoomState.readyPending()) status = Component.translatable("screen.veiled.room.readiness.acknowledging");
        else if (ClientRoomState.readyFeedback() != null)
            status = Component.translatable("screen.veiled.room.ready_result." + ClientRoomState.readyFeedback().status().name().toLowerCase(java.util.Locale.ROOT));
        else if (ClientRoomState.readyContextChange() != null) status = Component.translatable(ClientRoomState.readyContextChange());
        else if (ClientHostedMapProgress.active()) status = ClientHostedMapProgress.label();
        else if (ClientHostedMapSelection.awaitingResult())
            status = Component.translatable("hosting.veiled.selecting").append(" · ").append(ClientHostedMapSelection.submitted().selection().mapId());
        else if (ClientHostedMapSelection.result() != null && !ClientHostedMapSelection.result().errorKey().isEmpty())
            status = Component.translatable(ClientHostedMapSelection.result().errorKey());
        g.text(font, font.plainSubstrByWidth(status.getString(), Math.max(1, width - 16)), 8, layout.status().top() + 2, 0xFFFFFF77, false);
        super.extractRenderState(g, x, y, delta);
    }
    private int lobbyPlayersTop(net.methanium.veiled.network.view.setup.room.RoomView room) {
        boolean hasReadyControl = !capabilities.manageSharing() && minecraft.player != null
            && room.players().stream().anyMatch(player -> player.playerId().equals(minecraft.player.getUUID()));
        return hasReadyControl ? 28 : 4;
    }
    private void rememberLobbyAnchor() {
        var room = ClientRoomState.view();
        if (state.section != RoomUiState.Section.LOBBY || state.presets || room == null || room.players().isEmpty()) return;
        int top = lobbyPlayersTop(room);
        int width = Math.max(1, this.width - 16);
        for (int i = 0; i < room.players().size(); i++) {
            var player = room.players().get(i);
            int next = top + RoomPlayerRows.rowHeight(font, player, room.stage(), width);
            if (scroll.offset() < next || i + 1 == room.players().size()) {
                state.page(state.section).anchor = new RoomUiState.Anchor(player.playerId().toString(), scroll.offset() - top);
                return;
            }
            top = next;
        }
    }
    private void restoreLobbyAnchor(net.methanium.veiled.network.view.setup.room.RoomView room) {
        if (state == null || state.section != RoomUiState.Section.LOBBY || state.presets) return;
        var anchor = state.page(state.section).anchor;
        if (anchor == null) return;
        int top = lobbyPlayersTop(room);
        int width = Math.max(1, this.width - 16);
        for (var player : room.players()) {
            if (player.playerId().toString().equals(anchor.rowKey())) {
                scroll.scrollTo(top + anchor.offsetInRow(), Integer.MAX_VALUE, layout.body().height());
                return;
            }
            top += RoomPlayerRows.rowHeight(font, player, room.stage(), width);
        }
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        if (viewport != null && layout.body().contains(x, y)) return viewport.mouseScrolled(x, y, h, v);
        if (editorPanel == null && layout != null && layout.body().contains(x, y) && scroll.scroll(v, contentHeight, layout.body().height())) { rememberLobbyAnchor(); rebuildWidgets(); return true; }
        return super.mouseScrolled(x, y, h, v);
    }
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (viewport != null && layout.body().contains(event.x(), event.y())) { setFocused(viewport); return viewport.mouseClicked(event, doubleClick); }
        boolean handled = super.mouseClicked(event, doubleClick);
        if (layout != null && layout.navigation().contains(event.x(), event.y()) && editor != null && viewport != null) {
            var page = state.page(state.section);
            var field = page.focusedField;
            if (field != null && editor.children().contains(field)) {
                setFocused(viewport);
                viewport.setFocused(editorPanel);
                editorPanel.setFocused(editor);
                editor.setFocused(field);
                field.setCursorPosition(page.cursor);
                field.setHighlightPos(page.selection);
            }
        }
        return handled;
    }
    @Override public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        return viewport != null && getFocused() == viewport ? viewport.mouseDragged(event, dx, dy) : super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return viewport != null && getFocused() == viewport ? viewport.mouseReleased(event) : super.mouseReleased(event);
    }
    public boolean ownsEditor(Screen screen) { return screen == editor; }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) { onClose(); return true; }
        return super.keyPressed(event);
    }
    @Override public void onClose() { minecraft.gui.setScreen(RoomNavigation.roomChild(this, new RoomOptionsScreen(this))); }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void refreshFromView() {
        if (editorPanel != null) editorRefreshPending = true;
        else if (width > 0) rebuildWidgets();
    }
}
