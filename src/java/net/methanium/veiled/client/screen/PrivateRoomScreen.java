package net.methanium.veiled.client.screen;

import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.hosting.*;
import net.methanium.veiled.client.voice.RoomVoiceStrip;
import net.methanium.veiled.network.payload.setup.SetLobbyParticipantStatePayload;
import net.methanium.veiled.network.view.RoomPlayerView;
import net.methanium.veiled.network.view.RoomStage;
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
    private Button apply, discard, start;
    private long roomRevision = -1;
    private net.methanium.veiled.network.view.SetupCapabilities capabilities;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    private RoomPanelViewport viewport;
    private RoomEditorPanel editorPanel;
    private Screen editor;
    private final java.util.EnumMap<RoomUiState.Section, RoomEditorPanel> editors = new java.util.EnumMap<>(RoomUiState.Section.class);
    private final java.util.EnumMap<RoomUiState.Section, Screen> editorScreens = new java.util.EnumMap<>(RoomUiState.Section.class);
    private boolean editorRefreshPending;
    private String highlightedSetting;
    private net.methanium.veiled.config.GameSettingSection highlightedSection;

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
    void showIssue(net.methanium.veiled.network.view.MatchSetupIssueView issue) {
        switch (issue.destination()) {
            case PARTICIPANTS -> select(RoomUiState.Section.LOBBY);
            case MAP_SELECTION -> select(RoomUiState.Section.MAP);
            case ROLES -> select(RoomUiState.Section.ROLES);
            case GAME_SETTING -> {
                var definition = net.methanium.veiled.config.GameSettingCatalog.require(issue.path());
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
        if (!capabilities.editSetup() && (state.section == RoomUiState.Section.ROLES || state.section == RoomUiState.Section.RULES)) state.section = RoomUiState.Section.LOBBY;
        layout = RoomLayout.measure(width, height);
        invite = HostInvitePanel.forLocalOwner(invite);
        if (invite != null && layout.header().height() == HostInvitePanel.COMPACT_HEIGHT && width >= 80) {
            invite.measure(font, width, HostInvitePanel.COMPACT_HEIGHT);
            invite.init(font, 0, 0, this::addRenderableWidget);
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
        start = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup.start"), ignored -> start()).bounds(part * 3, layout.actions().top(), part, 20).build());
        var preview = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard.public_preview"), ignored -> {
            var draftPreview = model.preview();
            var document = ClientBookReferenceState.documentForMatch(null);
            if (model.dirty() && draftPreview != null && draftPreview.book() != null)
                minecraft.gui.setScreen(RoomNavigation.setupChild(this, new SetupPublicRulesPreviewScreen(this, draftPreview)));
            else if (!model.dirty() && document != null)
                minecraft.gui.setScreen(RoomNavigation.referenceChild(this, new SetupPublicRulesPreviewScreen(this, document)));
        }).bounds(part * 2, layout.actions().top(), part, 20).build());
        preview.active = capabilities.viewReferences();
        voice = RoomVoiceStrip.add(this, width, layout.voice().top(), this::addRenderableWidget);
        updateActions();
    }
    private void body(net.methanium.veiled.network.view.RoomView room) {
        int y = layout.body().top() + 4 - scroll.offset(), x = 8, w = Math.max(1, width - 16);
        int initial = y;
        if (state.section == RoomUiState.Section.LOBBY) {
            var own = minecraft.player == null ? null : room.players().stream().filter(p -> p.playerId().equals(minecraft.player.getUUID())).findFirst().orElse(null);
            if (own != null) {
                var ready = bodyButton(Component.translatable(ClientRoomState.readyPending() ? "screen.veiled.room.retry_ready" : own.ready() ? "screen.veiled.room.not_ready" : "screen.veiled.room.ready"), x, y, w, () -> ClientRoomState.setReady(!own.ready()));
                ready.active = own.included() && own.online() && own.waitingVoice() && room.stage() == RoomStage.WAITING;
                y += 24;
            }
            for (var p : room.players()) {
                var label = Component.literal(p.name() + " · ").append(Component.translatable(p.ready() ? "screen.veiled.room.ready" : "screen.veiled.room.not_ready"));
                bodyButton(label, x, y, w, () -> {}).active = false;
                y += 24;
                int choiceWidth = Math.max(1, w / 3);
                for (var choice : net.methanium.veiled.server.JoinState.values()) {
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
                bodyButton(Component.translatable("screen.veiled.setup.issues"), x, y, w, () -> minecraft.gui.setScreen(new SetupIssuesScreen(this))); y += 24;
            }
            if (capabilities.editSetup()) {
                bodyButton(Component.translatable("screen.veiled.dashboard.presets"), x, y, w, () -> {
                    var presets = new SetupDashboardScreen();
                    minecraft.gui.setScreen(RoomNavigation.setupChild(this, presets));
                    presets.showPresets();
                }); y += 24;
            }
            bodyButton(Component.translatable("screen.veiled.room.book"), x, y, w, this::showBook).active = capabilities.viewReferences(); y += 24;
            if (capabilities.manageSharing()) { bodyButton(Component.translatable("hosting.veiled.controls"), x, y, w, () -> PrivateHosting.openControls(this)); y += 24; }
            bodyButton(Component.translatable("screen.veiled.room.options"), x, y, w, this::onClose); y += 24;
        } else if (state.section == RoomUiState.Section.MAP) {
            bodyButton(Component.translatable("screen.veiled.dashboard.select_or_update_map"), x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.setupChild(this, new HostCatalogueScreen(this, true)))).active = capabilities.editSetup() && !model.busy(); y += 24;
            bodyButton(Component.translatable("screen.veiled.dashboard.browse_cartography"), x, y, w, () -> minecraft.gui.setScreen(RoomNavigation.referenceChild(this, new PublishedCartographyScreen(this)))); y += 24;
        } else if (state.section == RoomUiState.Section.ROLES) {
            bodyButton(Component.translatable("screen.veiled.setup.edit_roles"), x, y, w, () -> minecraft.gui.setScreen(new RosterSetupScreen(this))); y += 24;
        } else {
            bodyButton(Component.translatable("screen.veiled.setup.game_settings"), x, y, w, () -> minecraft.gui.setScreen(new SetupGameSettingsScreen(this))); y += 24;
            var document = ClientBookReferenceState.documentForMatch(null);
            bodyButton(Component.translatable("screen.veiled.dashboard.public_preview"), x, y, w, () -> minecraft.gui.setScreen(model.dirty() ? new SetupPublicRulesPreviewScreen(this, model.preview()) : new SetupPublicRulesPreviewScreen(this, document))).active = model.dirty() ? model.preview() != null && model.preview().book() != null : document != null; y += 24;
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
        start.setMessage(Component.translatable(model.startPending() ? "screen.veiled.setup.retry_start" : "screen.veiled.match_setup.start"));
    }
    @Override public void tick() {
        var room = ClientRoomState.view();
        if (room == null) return;
        var next = HostInvitePanel.forLocalOwner(invite);
        boolean rebuild = next != invite || !room.capabilities().equals(capabilities)
            || editorPanel == null && roomRevision != room.roomRevision();
        invite = next; roomRevision = room.roomRevision();
        if (invite != null && layout != null && layout.header().height() == HostInvitePanel.COMPACT_HEIGHT && width >= 80) invite.tick(font);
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
        if (apply != null) updateActions();
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) { g.fill(0, 0, width, height, 0xB0161B22); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (layout == null) return;
        if (invite != null && layout.header().height() == HostInvitePanel.COMPACT_HEIGHT && width >= 80) invite.extract(g, font);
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
            if (ClientHostedMapProgress.active()) status = ClientHostedMapProgress.label();
            else if (ClientHostedMapSelection.awaitingResult()) status = Component.translatable("hosting.veiled.selecting");
            else if (ClientHostedMapSelection.result() != null && !ClientHostedMapSelection.result().errorKey().isEmpty())
                status = Component.translatable(ClientHostedMapSelection.result().errorKey());
        }
        if (ClientHostedMapProgress.active()) status = ClientHostedMapProgress.label();
        else if (ClientHostedMapSelection.awaitingResult())
            status = Component.translatable("hosting.veiled.selecting").append(" · ").append(ClientHostedMapSelection.submitted().selection().mapId());
        else if (ClientHostedMapSelection.result() != null && !ClientHostedMapSelection.result().errorKey().isEmpty())
            status = Component.translatable(ClientHostedMapSelection.result().errorKey());
        g.text(font, font.plainSubstrByWidth(status.getString(), Math.max(1, width - 16)), 8, layout.status().top() + 2, 0xFFFFFF77, false);
        super.extractRenderState(g, x, y, delta);
    }
    private void rememberLobbyAnchor() {
        var room = ClientRoomState.view();
        if (state.section != RoomUiState.Section.LOBBY || room == null || room.players().isEmpty()) return;
        int playerTop = minecraft.player != null && room.players().stream().anyMatch(p -> p.playerId().equals(minecraft.player.getUUID())) ? 28 : 4;
        int index = Math.clamp((scroll.offset() - playerTop) / 48, 0, room.players().size() - 1);
        state.page(state.section).anchor = new RoomUiState.Anchor(room.players().get(index).playerId().toString(),
            scroll.offset() - playerTop - index * 48);
    }
    private void restoreLobbyAnchor(net.methanium.veiled.network.view.RoomView room) {
        if (state == null || state.section != RoomUiState.Section.LOBBY) return;
        var anchor = state.page(state.section).anchor;
        if (anchor == null) return;
        int playerTop = minecraft.player != null && room.players().stream().anyMatch(p -> p.playerId().equals(minecraft.player.getUUID())) ? 28 : 4;
        for (int i = 0; i < room.players().size(); i++) if (room.players().get(i).playerId().toString().equals(anchor.rowKey())) {
            scroll.scrollTo(playerTop + i * 48 + anchor.offsetInRow(), Integer.MAX_VALUE, layout.body().height());
            return;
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
