package net.methanium.veiled.client.screen;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.*;
import net.methanium.veiled.network.payload.setup.*;
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.network.view.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class SetupDashboardScreen extends Screen implements MatchSetupOwnedScreen, MatchSetupViewConsumer {
    private enum Section { OVERVIEW, PLAYERS, MAP, ROLES, RULES, PRESETS }
    private record Label(Component text, int y, int color) {}
    private final SetupDashboardModel model = SetupDashboardModel.get();
    private final List<Label> labels = new ArrayList<>();
    private final VerticalScrollState scroll = new VerticalScrollState();
    private Section section = Section.OVERVIEW;
    private UUID pendingSnapshotRequest;
    private int waitTicks, attempts;
    private Component snapshotError;
    private boolean loaded;
    private int y, contentHeight;
    private long modelRevision;
    private Button admissions;
    public SetupDashboardScreen() { super(Component.translatable("screen.veiled.match_setup")); RoomNavigation.child(this); }
    @Override public boolean isPauseScreen() { return false; }
    private int top() { return width < 600 ? 82 : 56; }
    private net.methanium.veiled.client.voice.RoomVoiceFooter voiceFooter;
    private int bottom() { return height - 104; }
    private int left() { return SetupLayout.left(width); }
    private int contentWidth() { return SetupLayout.contentWidth(width); }
    @Override public void tick() {
        if(voiceFooter!=null)voiceFooter.tick();
        if (!loaded && pendingSnapshotRequest == null && attempts < 3 && snapshotError == null) requestSnapshot();
        else if (pendingSnapshotRequest != null && ++waitTicks >= 100) {
            pendingSnapshotRequest = null;
            if (attempts >= 3) snapshotError = Component.translatable("error.veiled.setup.timeout");
            rebuildWidgets();
        }
        if (modelRevision != model.revision()) { modelRevision = model.revision(); rebuildWidgets(); }
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (admissions!=null && host!=null && host.server()!=null) {
            int count=net.methanium.veiled.server.hosting.HostedAdmissions.pending(host.server()).size();
            admissions.setMessage(Component.translatable(count==0?"hosting.veiled.controls":"hosting.veiled.pending_requests",count));
        }
    }
    private void requestSnapshot() {
        pendingSnapshotRequest = UUID.randomUUID(); waitTicks = 0; attempts++;
        ClientPlayNetworking.send(new RequestMatchSetupPayload(pendingSnapshotRequest));
    }
    public void snapshotReceived(UUID request, boolean changed) {
        if (request.equals(pendingSnapshotRequest) || request.equals(SetupSnapshotPayload.PUSH)) {
            pendingSnapshotRequest = null; snapshotError = null; loaded = true; rebuildWidgets();
        }
    }
    public void snapshotFailed(UUID request, Component reason) {
        if (request.equals(pendingSnapshotRequest)) { pendingSnapshotRequest = null; loaded = false; snapshotError = reason.copy(); rebuildWidgets(); }
    }
    public void startRejected() { rebuildWidgets(); }
    @Override public void refreshFromMatchSetup() { rebuildWidgets(); }
    public void showMaps() { select(Section.MAP); }
    public void showParticipants() { select(Section.PLAYERS); }
    public void showPresets() { select(Section.PRESETS); }
    private void select(Section next) { section = next; scroll.clamp(0, 0); rebuildWidgets(); }
    @Override protected void init() {
        labels.clear();
        voiceFooter=RoomNavigation.required()?net.methanium.veiled.client.voice.RoomVoiceFooter.add(this,width,height-78,this::addRenderableWidget):null;
        int columns = width < 600 ? 3 : 6, w = Math.max(1, (width - 16) / columns);
        for (var s : Section.values()) addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard." + s.name().toLowerCase(Locale.ROOT)),
            ignored -> select(s)).bounds(8 + s.ordinal() % columns * w, 26 + s.ordinal() / columns * 24, w - 2, 20).build()).active = s != section;
        var snapshot = ClientSetupSnapshotState.current();
        y = top() - scroll.offset();
        if (snapshot != null) switch (section) {
            case OVERVIEW -> overview(snapshot);
            case PLAYERS -> players(snapshot);
            case MAP -> maps(snapshot);
            case ROLES -> roles(snapshot);
            case RULES -> rules();
            case PRESETS -> presets(snapshot);
        }
        contentHeight = y + scroll.offset() - top();
        scroll.clamp(contentHeight, Math.max(0, bottom() - top()));
        int footer = height - 26, part = Math.max(1, (contentWidth() - 12) / 3);
        var apply = addRenderableWidget(Button.builder(Component.translatable(ClientSetupOperations.awaitingAcknowledgment()
            ? "screen.veiled.setup.retry_apply" : "screen.veiled.game_settings.apply"), ignored -> {
                if (ClientSetupOperations.awaitingAcknowledgment()) ClientSetupOperations.retry(); else model.apply();
            }).bounds(left(), footer, part, 20).build());
        apply.active = model.canApply() || ClientSetupOperations.awaitingAcknowledgment();
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard.discard"), ignored -> model.discard())
            .bounds(left() + part + 6, footer, part, 20).build()).active = model.dirty() && !model.busy();
        addRenderableWidget(Button.builder(Component.translatable(model.startPending() ? "screen.veiled.setup.retry_start" : "screen.veiled.match_setup.start"), ignored -> {
            var room = ClientRoomState.view();
            var unready = room == null || room.mode() != WaitingMode.PRIVATE_ROOM ? List.<String>of()
                : room.players().stream().filter(p -> p.included() && p.online() && !p.ready()).map(RoomPlayerView::name).toList();
            var offline = room == null || room.mode() != WaitingMode.PRIVATE_ROOM ? List.<String>of()
                : room.players().stream().filter(p -> p.included() && !p.online()).map(RoomPlayerView::name).toList();
            if ((!unready.isEmpty() || !offline.isEmpty()) && !model.startPending()) minecraft.gui.setScreen(new SetupConfirmScreen(this,
                Component.translatable("screen.veiled.room.start_review",unready.isEmpty()?Component.translatable("command.veiled.none"):Component.literal(String.join(", ",unready)),
                    offline.isEmpty()?Component.translatable("command.veiled.none"):Component.literal(String.join(", ",offline))), () -> model.start(room)));
            else model.start(room);
            rebuildWidgets();
        }).bounds(left() + (part + 6) * 2, footer, part, 20).build()).active = model.startPending() || loaded && snapshot != null && snapshot.matchSetup().ready()
            && !model.dirty() && !model.busy();
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose()).bounds(width - 60, 3, 56, 18).build());
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (host!=null && host.state()==net.methanium.veiled.client.hosting.HostController.State.RUNNING) {
            admissions=addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.controls"),ignored ->
                minecraft.gui.setScreen(RoomNavigation.child(new net.methanium.veiled.client.hosting.HostControlsScreen(this,host))))
                .bounds(4,3,Math.min(180,Math.max(80,width/3)),18).build());
        } else admissions=null;
        if (snapshotError != null) addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.retry"), ignored -> {
            attempts = 0; snapshotError = null; requestSnapshot(); rebuildWidgets();
        }).bounds(left(), top(), contentWidth(), 20).build());
        if (snapshot != null && !snapshot.matchSetup().issues().isEmpty()) addRenderableWidget(Button.builder(
            Component.translatable("screen.veiled.setup.issues"), ignored -> minecraft.gui.setScreen(new SetupIssuesScreen(this)))
            .bounds(left(), height - 54, contentWidth(), 20).build());
    }
    private void overview(SetupSnapshotPayload snapshot) {
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (host!=null && host.internetDisconnected()) label(Component.translatable("hosting.veiled.sharing_disconnected"),0xFFFF7777);
        label(Component.translatable("screen.veiled.dashboard.map_value", Objects.toString(model.mapId(), "?")), 0xFFFFFFFF);
        label(Component.translatable("screen.veiled.setup.players_summary", snapshot.matchSetup().roster().playerCount(),
            snapshot.matchSetup().participants().stream().filter(LobbyParticipantView::online).count()), 0xFFFFFFFF);
        if (model.dirty()) {
            label(Component.translatable("screen.veiled.setup.unsaved_changes"), 0xFFFFFF55);
            var preview = model.preview();
            if (preview != null) {
                if (preview.roster() != null) for (var a : preview.roster().archetypes()) label(
                    Component.translatable("archetype.veiled." + a.archetype().toLowerCase(Locale.ROOT)).append(": " + a.configuredCount()), 0xFFCCCCCC);
                for (var difference : preview.differences()) label(Component.translatable("setting.veiled." + GameSettingText.snakeCase(difference.settingId()))
                    .append(": " + difference.currentValue() + " → " + difference.proposedValue()), 0xFFCCCCCC);
            }
        }
        for (var issue : snapshot.matchSetup().issues()) label(MatchSetupIssueText.message(issue), issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR ? 0xFFFF7777 : 0xFFFFFF77);
    }
    private void players(SetupSnapshotPayload snapshot) {
        label(Component.translatable("screen.veiled.dashboard.live_players"), 0xFFFFFF77);
        for (var p : snapshot.matchSetup().participants()) {
            var name = Component.literal(p.name()).append(" · ").append(Component.translatable("screen.veiled.setup.participant." + p.state().name().toLowerCase(Locale.ROOT)));
            action(name, () -> {
                var next = switch (p.state()) { case UNDECIDED -> net.methanium.veiled.server.JoinState.EXPLICIT_YES;
                    case EXPLICIT_YES -> net.methanium.veiled.server.JoinState.EXPLICIT_NO; case EXPLICIT_NO -> net.methanium.veiled.server.JoinState.UNDECIDED; };
                ClientPlayNetworking.send(new SetLobbyParticipantStatePayload(p.playerId(), next));
            });
            label(Component.translatable(p.online() ? "screen.veiled.dashboard.online" : "screen.veiled.setup.offline"), 0xFFAAAAAA);
        }
    }
    private void maps(SetupSnapshotPayload snapshot) {
        boolean pinned = ClientRoomState.view() != null && ClientRoomState.view().mode() == WaitingMode.PRIVATE_ROOM;
        if (pinned) action(Component.translatable("screen.veiled.dashboard.select_or_update_map"), () -> minecraft.gui.setScreen(
            RoomNavigation.child(new net.methanium.veiled.client.hosting.HostCatalogueScreen(this, true))));
        action(Component.translatable("screen.veiled.dashboard.browse_cartography"), () -> minecraft.gui.setScreen(RoomNavigation.child(new PublishedCartographyScreen(this))));
        for (var map : snapshot.matchSetup().maps()) {
            var button = action(Component.literal(map.displayName()).append(map.id().equals(model.mapId()) ? " ✓" : ""), () -> {
                if (snapshot.matchSetup().overrideCount() > 0) minecraft.gui.setScreen(new MapOverrideChoiceScreen(this, map));
                else ClientSetupOperations.send(new SelectMatchMapPayload(map.id(), false));
            });
            button.active = !model.busy() && (!pinned || map.id().equals(snapshot.matchSetup().selectedMapId()));
        }
    }
    private void roles(SetupSnapshotPayload snapshot) {
        var roster = model.rosterView();
        if (roster == null) return;
        action(Component.translatable("screen.veiled.setup.edit_roles"), () -> minecraft.gui.setScreen(new RosterSetupScreen(this)));
        for (var preset : roster.presets()) action(presetName(preset.id()), () -> ClientSetupOperations.send(new ApplyRosterPresetPayload(preset.id())))
            .active = preset.supportsCurrentPlayerCount() && !model.busy();
    }
    private void rules() {
        action(Component.translatable("screen.veiled.setup.game_settings"), () -> minecraft.gui.setScreen(new SetupGameSettingsScreen(this)));
        action(Component.translatable("screen.veiled.dashboard.public_preview"), () -> minecraft.gui.setScreen(new SetupPublicRulesPreviewScreen(this, model.preview())))
            .active = model.preview() != null && model.preview().book() != null;
    }
    private void presets(SetupSnapshotPayload snapshot) {
        label(Component.translatable("screen.veiled.setup.match_preset_help"), 0xFFAAAAAA);
        for (var preset : snapshot.matchPresets()) {
            action(Component.literal(preset.id()), () -> ClientSetupOperations.send(new ApplyMatchPresetPayload(preset.id())))
                .active = preset.applicable() && !model.busy();
            for (var difference : preset.changes()) label(Component.translatable("setting.veiled." + GameSettingText.snakeCase(difference.settingId()))
                .append(": " + difference.currentValue() + " → " + difference.proposedValue()), 0xFFAAAAAA);
            if (!preset.applicable()) label(Component.translatable(preset.errorKey()), 0xFFFF7777);
        }
    }
    static Component presetName(String id) { return Component.translatable("preset.veiled." + id + ".name"); }
    private void label(Component text, int color) { labels.add(new Label(text, y, color)); y += font.split(text, contentWidth()).size() * (font.lineHeight + 2) + 4; }
    private Button action(Component text, Runnable action) {
        var button = addRenderableWidget(Button.builder(text, ignored -> action.run()).bounds(left(), y, contentWidth(), 20).build());
        button.visible = y >= top() && y + 20 <= bottom(); y += 24; return button;
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        if (scroll.scroll(v, contentHeight, Math.max(0, bottom() - top()))) { rebuildWidgets(); return true; }
        return super.mouseScrolled(x, y, h, v);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta); VeiledScreenText.title(g, font, title, width);
        g.enableScissor(0, top(), width, Math.max(top(), bottom()));
        for (var label : labels) {
            int line = label.y(); for (var text : font.split(label.text(), contentWidth())) { g.text(font, text, left(), line, label.color(), false); line += font.lineHeight + 2; }
        }
        g.disableScissor();
        var snapshot = ClientSetupSnapshotState.current();
        Component reason = snapshotError != null ? snapshotError : model.error() != null ? model.error()
            : model.busy() ? Component.translatable("screen.veiled.setup.operation_pending")
            : model.dirty() ? Component.translatable("screen.veiled.dashboard.apply_before_start")
            : !loaded || snapshot == null ? Component.translatable("screen.veiled.setup.loading")
            : !snapshot.matchSetup().ready() ? snapshot.matchSetup().issues().stream()
                .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR)
                .findFirst().map(MatchSetupIssueText::message).orElse(Component.translatable("error.veiled.match.start_blocked"))
            : Component.translatable("screen.veiled.setup.configuration_ready");
        int top = height - 94;
        for (var line : font.split(reason, contentWidth())) { if (top >= height - 56) break; g.text(font, line, left(), top, 0xFFFFFF77, false); top += font.lineHeight + 2; }
    }
    @Override public void onClose() { if (RoomNavigation.required()) RoomNavigation.openRoot(); else minecraft.gui.setScreen(null); }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (minecraft.options.keyInventory.matches(event)) { onClose(); return true; }
        return super.keyPressed(event);
    }
}
