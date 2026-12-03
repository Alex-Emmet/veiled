package net.methanium.veiled.client.screen.setup.dashboard;

import net.methanium.veiled.client.hosting.HostCataloguePage;
import net.methanium.veiled.client.screen.setup.room.RoomPage;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.setup.roster.RosterSetupPage;
import net.methanium.veiled.client.screen.setup.settings.GameSettingsPage;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.components.EditBox;

import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;
import net.methanium.veiled.client.screen.cartography.editor.MapOverrideChoiceScreen;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.setup.settings.GameSettingText;
import net.methanium.veiled.client.screen.setup.settings.SetupGameSettingsScreen;

import net.methanium.veiled.client.screen.setup.roster.RosterSetupScreen;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.hosting.HostInvitePanel;
import net.methanium.veiled.client.hosting.PrivateHosting;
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
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class SetupDashboardScreen extends Screen implements MatchSetupOwnedScreen, MatchSetupViewConsumer {
    private enum Section { OVERVIEW, PLAYERS, MAP, ROLES, RULES, PRESETS }
    private record Label(Component text, int y, int color) {}
    private SetupDashboardModel model = SetupDashboardModel.get();
    private final java.util.EnumMap<Section, RoomPage> pages = new java.util.EnumMap<>(Section.class);
    private final java.util.EnumMap<Section, EditBox> focus = new java.util.EnumMap<>(Section.class);
    private RoomPage activePage;
    private UiRect pageBody;
    private final List<Label> labels = new ArrayList<>();
    private final VerticalScrollState scroll = new VerticalScrollState();
    private final VerticalScrollState pageScroll = new VerticalScrollState();
    private Section section = Section.OVERVIEW;
    private long recoveryRevision, roomRevision = -1;
    private long rosterUpdates = -1;
    private int rosterOffset;
    private int y, contentHeight, bodyBottom, virtualHeight, statusTop, inviteHeight;
    private boolean measuring;
    private Component status;
    private HostInvitePanel invite;
    private long modelRevision;
    private Button admissions;
    public SetupDashboardScreen() {
        super(Component.translatable("screen.veiled.match_setup")); RoomNavigation.child(this);
        net.methanium.veiled.client.diagnostics.ClientUiOpening.begin("setup", ClientSetupSnapshotState.available() != null);
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractBackground(g, x, y, delta);
        net.methanium.veiled.client.diagnostics.ClientUiOpening.background(this, "unknown");
    }
    @Override public boolean isPauseScreen() { return false; }
    private int top() { return (width < 600 ? 82 : 56) - pageScroll.offset(); }
    private net.methanium.veiled.client.voice.RoomVoiceFooter voiceFooter;
    private int bottom() { return bodyBottom; }
    private int left() { return SetupLayout.left(width); }
    private int contentWidth() { return SetupLayout.contentWidth(width); }
    @Override public void tick() {
        if(voiceFooter!=null)voiceFooter.tick();
        var room = ClientRoomState.view();
        if (section == Section.PLAYERS && room != null) {
            clampRosterOffset(room);
            ClientRoomState.rosterRows(rosterOffset, net.methanium.veiled.network.codec.setup.RoomProtocolLimits.ROSTER_PAGE_SIZE);
        }
        boolean rebuild = recoveryRevision != ClientSetupRecovery.revision() || roomRevision != (room == null ? -1 : room.roomRevision());
        if (rebuild) {
            recoveryRevision = ClientSetupRecovery.revision();
            roomRevision = room == null ? -1 : room.roomRevision();
        }
        if (modelRevision != model.revision()) { modelRevision = model.revision(); rebuild = true; }
        if (section == Section.PLAYERS && rosterUpdates != ClientRoomState.rosterUpdates()) {
            rosterUpdates = ClientRoomState.rosterUpdates();
            rebuild = true;
        }
        var nextInvite = HostInvitePanel.forLocalOwner(invite);
        boolean inviteChanged = nextInvite != invite;
        invite = nextInvite;
        if (inviteChanged || invite != null && invite.tick(font)) rebuild = true;
        if (rebuild) rebuildWidgets();
        if (activePage != null) activePage.tick();
        var summary = net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter.current(
            net.methanium.veiled.client.hosting.PrivateHosting.host());
        if (admissions != null) {
            int count = summary == null ? 0 : summary.requests().size();
            admissions.active = summary != null;
            admissions.setMessage(Component.translatable(count == 0 ? "hosting.veiled.controls" : "hosting.veiled.pending_requests", count));
        }
    }
    public void startRejected() { rebuildWidgets(); }
    @Override public void refreshFromMatchSetup() { rebuildWidgets(); }
    public void showMaps() { select(Section.MAP); }
    public void showParticipants() { select(Section.PLAYERS); }
    public void showPresets() { select(Section.PRESETS); }
    private void select(Section next) {
        rememberFocus();
        setFocused(null);
        setDragging(false);
        section = next;
        scroll.reset();
        rebuildWidgets();
    }

    private void rememberFocus() {
        if (getFocused() instanceof EditBox field && children().contains(field)) focus.put(section, field);
    }

    @Override protected void rebuildWidgets() {
        rememberFocus();
        super.rebuildWidgets();
        var field = focus.get(section);
        if (field != null && field.visible && children().contains(field)) setFocused(field);
    }

    private RoomPage setupPage(SetupSnapshotPayload snapshot) {
        if (snapshot == null) return null;
        return switch (section) {
            case ROLES -> pages.computeIfAbsent(section, ignored -> new RosterSetupPage());
            case RULES -> pages.computeIfAbsent(section, ignored -> new GameSettingsPage());
            case MAP -> ClientRoomState.view() != null && ClientRoomState.view().mode() == WaitingMode.PRIVATE_ROOM
                ? pages.computeIfAbsent(section, ignored -> new HostCataloguePage()) : null;
            default -> null;
        };
    }
    @Override protected void init() {
        labels.clear();
        if (activePage != null) activePage.unmount();
        var currentModel = SetupDashboardModel.get();
        if (model != currentModel) {
            pages.values().forEach(RoomPage::close);
            pages.clear();
            focus.clear();
            model = currentModel;
        }
        invite = HostInvitePanel.forLocalOwner(invite);
        var snapshot = ClientSetupSnapshotState.available();
        status = status(snapshot);
        int statusHeight = font.split(status, contentWidth()).size() * (font.lineHeight + 2);
        boolean voice = RoomNavigation.required();
        boolean issues = snapshot != null && !snapshot.matchSetup().issues().isEmpty();
        int footerHeight = 6 + 20 + (issues ? 24 : 0) + (voice ? 24 : 0) + 4 + statusHeight + 4;
        int headerHeight = width < 600 ? 82 : 56;
        int minimumInvite = invite == null ? 0 : HostInvitePanel.COMPACT_HEIGHT;
        virtualHeight = Math.max(height, headerHeight + 24 + minimumInvite + footerHeight);
        pageScroll.clamp(virtualHeight, height);
        int offset = pageScroll.offset();
        int footer = virtualHeight - 26 - offset;
        int issuesTop = footer - 24;
        int voiceTop = footer - (issues ? 24 : 0) - 24;
        statusTop = footer - (issues ? 24 : 0) - (voice ? 24 : 0) - 4 - statusHeight;
        int footerTop = statusTop - 4;
        int inviteBudget = footerTop - top() - 24;
        inviteHeight = invite == null ? 0 : invite.measure(font, contentWidth(), inviteBudget);
        bodyBottom = footerTop - inviteHeight;
        if (invite != null) invite.init(font, left(), bodyBottom, this::addPageButton);
        voiceFooter=voice?net.methanium.veiled.client.voice.RoomVoiceFooter.add(this,width,voiceTop,this::addPageButton):null;
        int columns = width < 600 ? 3 : 6, w = Math.max(1, (width - 16) / columns);
        for (var s : Section.values()) addPageButton(Button.builder(Component.translatable("screen.veiled.dashboard." + s.name().toLowerCase(Locale.ROOT)),
            ignored -> select(s)).bounds(8 + s.ordinal() % columns * w, 26 + s.ordinal() / columns * 24 - offset, w - 2, 20).build()).active = s != section;
        activePage = setupPage(snapshot);
        int pageTop = Math.clamp(top(), 0, height);
        pageBody = new UiRect(left(), pageTop, width - left(), Math.clamp(bottom(), pageTop, height));
        if (activePage != null) {
            activePage.mount(new RoomPageHost(this, this::addRenderableWidget, this::removeWidget, pageBody));
        } else {
            measuring = true;
            y = top();
            body(snapshot);
            contentHeight = y - top();
            scroll.clamp(contentHeight, bottom() - top());
            measuring = false;
            y = top() - scroll.offset();
            body(snapshot);
        }
        int part = Math.max(1, (contentWidth() - 12) / 3);
        var apply = addPageButton(Button.builder(Component.translatable(ClientSetupOperations.awaitingAcknowledgment()
            ? "screen.veiled.setup.retry_apply" : "screen.veiled.game_settings.apply"), ignored -> {
                if (ClientSetupOperations.awaitingAcknowledgment()) ClientSetupOperations.retry(); else model.apply();
            }).bounds(left(), footer, part, 20).build());
        apply.active = model.canApply() || ClientSetupOperations.awaitingAcknowledgment();
        addPageButton(Button.builder(Component.translatable("screen.veiled.dashboard.discard"), ignored -> model.discard())
            .bounds(left() + part + 6, footer, part, 20).build()).active = model.dirty() && !model.busy();
        addPageButton(Button.builder(Component.translatable(model.startPending() ? "screen.veiled.setup.retry_start" : "screen.veiled.match_setup.start"), ignored -> {
            var room = ClientRoomState.view();
            var review = net.methanium.veiled.client.screen.setup.room.RoomStartReview.message(room);
            if (review != null && !model.startPending()) minecraft.gui.setScreen(new SetupConfirmScreen(this, review, () -> model.start(room)));
            else model.start(room);
            rebuildWidgets();
        }).bounds(left() + (part + 6) * 2, footer, part, 20).build()).active = snapshot != null && (model.startPending()
            || ClientSetupSnapshotState.revisionsCurrent() && snapshot.matchSetup().ready() && !model.dirty() && !model.busy());
        addPageButton(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose()).bounds(width - 60, 3 - offset, 56, 18).build());
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (host!=null && host.state()==net.methanium.veiled.client.hosting.HostController.State.RUNNING) {
            admissions=addPageButton(Button.builder(Component.translatable("hosting.veiled.controls"),ignored -> PrivateHosting.openControls(this))
                .bounds(4,3-offset,Math.min(180,Math.max(80,width/3)),18).build());
        } else admissions=null;
        if (issues) addPageButton(Button.builder(
            Component.translatable("screen.veiled.setup.issues"), ignored -> minecraft.gui.setScreen(new SetupIssuesScreen(this)))
            .bounds(left(), issuesTop, contentWidth(), 20).build());
    }
    private Button addPageButton(Button button) {
        button.visible = button.getY() >= 0 && button.getY() + button.getHeight() <= height;
        return addRenderableWidget(button);
    }
    private void body(SetupSnapshotPayload snapshot) {
        if (snapshot != null) switch (section) {
            case OVERVIEW -> overview(snapshot);
            case PLAYERS -> players();
            case MAP -> maps(snapshot);
            case ROLES, RULES -> { }
            case PRESETS -> presets(snapshot);
        }
    }
    private void overview(SetupSnapshotPayload snapshot) {
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if (host!=null && host.internetDisconnected()) label(Component.translatable("hosting.veiled.sharing_disconnected"),0xFFFF7777);
        label(Component.translatable("screen.veiled.dashboard.map_value", Objects.toString(model.mapId(), "?")), 0xFFFFFFFF);
        var room = ClientRoomState.view();
        label(Component.translatable("screen.veiled.setup.players_summary", snapshot.matchSetup().roster().playerCount(),
            room == null ? 0 : room.roster().online()), 0xFFFFFFFF);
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
    private int clampRosterOffset(RoomView room) {
        int end = net.methanium.veiled.network.codec.setup.RoomProtocolLimits.lastPageOffset(room.roster().size());
        rosterOffset = Math.min(rosterOffset, end);
        return end;
    }

    private void moveRosterPage(int offset) {
        rosterOffset = offset;
        scroll.reset();
        rebuildWidgets();
    }

    private void players() {
        label(Component.translatable("screen.veiled.dashboard.live_players"), 0xFFFFFF77);
        var room = ClientRoomState.view();
        if (room == null) return;
        int end = clampRosterOffset(room);
        int size = net.methanium.veiled.network.codec.setup.RoomProtocolLimits.ROSTER_PAGE_SIZE;
        if (end > 0) {
            int part = contentWidth() / 2;
            bodyAction(Component.translatable("gui.veiled.previous"), left(), part, () ->
                moveRosterPage(rosterOffset - size)).active = rosterOffset > 0;
            bodyAction(Component.translatable("gui.veiled.next"), left() + part, contentWidth() - part, () ->
                moveRosterPage(rosterOffset + size)).active = rosterOffset < end;
            y += 24;
        }
        for (var p : ClientRoomState.rosterRows(rosterOffset, size)) {
            var name = Component.literal(p.name()).append(" · ").append(Component.translatable("screen.veiled.setup.participant." + p.state().name().toLowerCase(Locale.ROOT)));
            action(name, () -> {
                var next = switch (p.state()) { case UNDECIDED -> net.methanium.veiled.connection.JoinState.EXPLICIT_YES;
                    case EXPLICIT_YES -> net.methanium.veiled.connection.JoinState.EXPLICIT_NO; case EXPLICIT_NO -> net.methanium.veiled.connection.JoinState.UNDECIDED; };
                var current = ClientRoomState.view();
                if (current != null && current.capabilities().editSetup()
                        && current.roster().revision() == room.roster().revision()) {
                    ClientPlayNetworking.send(new SetLobbyParticipantStatePayload(room.roomEpoch(), UUID.randomUUID(),
                        room.preferenceRevision(), p.playerId(), next));
                }
            });
            label(Component.translatable(p.online() ? "screen.veiled.dashboard.online" : "screen.veiled.setup.offline"), 0xFFAAAAAA);
        }
    }
    private void maps(SetupSnapshotPayload snapshot) {
        action(Component.translatable("screen.veiled.dashboard.browse_cartography"), () -> minecraft.gui.setScreen(RoomNavigation.child(new PublishedCartographyScreen(this))));
        for (var map : snapshot.matchSetup().maps()) {
            var button = action(Component.literal(map.displayName()).append(map.id().equals(model.mapId()) ? " ✓" : ""), () -> {
                if (snapshot.matchSetup().overrideCount() > 0) minecraft.gui.setScreen(new MapOverrideChoiceScreen(this, map));
                else ClientSetupOperations.send(new SelectMatchMapPayload(map.id(), false));
            });
            var publicationIssue = map.publicationIssue();
            button.active = !model.busy() && publicationIssue.isEmpty();
            publicationIssue.ifPresent(issue -> label(MatchSetupIssueText.message(issue), 0xFFAAAAAA));
        }
    }
    private void presets(SetupSnapshotPayload snapshot) {
        label(Component.translatable("screen.veiled.setup.match_preset_help"), 0xFFAAAAAA);
        action(Component.translatable("screen.veiled.room.undo_preset"), model::undoPreset).active = model.canUndoPreset();
        for (var preset : snapshot.matchPresets()) {
            action(Component.literal(preset.id()), () -> ClientSetupOperations.send(new ApplyMatchPresetPayload(preset.id())))
                .active = preset.applicable() && !model.busy();
            for (var difference : preset.changes()) label(Component.translatable("setting.veiled." + GameSettingText.snakeCase(difference.settingId()))
                .append(": " + difference.currentValue() + " → " + difference.proposedValue()), 0xFFAAAAAA);
            if (!preset.applicable()) label(Component.translatable(preset.errorKey()), 0xFFFF7777);
        }
    }
    static Component presetName(String id) { return Component.translatable("preset.veiled." + id + ".name"); }
    private void label(Component text, int color) { if (!measuring) labels.add(new Label(text, y, color)); y += font.split(text, contentWidth()).size() * (font.lineHeight + 2) + 4; }
    private Button action(Component text, Runnable action) {
        var button = bodyAction(text, left(), contentWidth(), action);
        y += 24;
        return button;
    }

    private Button bodyAction(Component text, int x, int width, Runnable action) {
        var button = Button.builder(text, ignored -> action.run()).bounds(x, y, width, 20).build();
        if (!measuring) {
            button.visible = y >= top() && y + 20 <= bottom() && y >= 0 && y + 20 <= height;
            addRenderableWidget(button);
        }
        return button;
    }
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        var previous = section;
        boolean handled = super.mouseClicked(event, doubleClick);
        var field = focus.get(section);
        if (previous != section && field != null && field.visible && children().contains(field)) setFocused(field);
        return handled;
    }

    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        if (activePage != null && pageBody.contains(x, y) && activePage.scroll(v)) return true;
        if (activePage == null && y >= Math.max(0, top()) && y < Math.min(height, bottom())
                && scroll.scroll(v, contentHeight, bottom() - top())) { rebuildWidgets(); return true; }
        if (pageScroll.scroll(v, virtualHeight, height)) { rebuildWidgets(); return true; }
        return super.mouseScrolled(x, y, h, v);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (invite != null) invite.extract(g, font);
        super.extractRenderState(g, x, y, delta);
        g.pose().pushMatrix();
        g.pose().translate(0, -pageScroll.offset());
        VeiledScreenText.title(g, font, title, width);
        g.pose().popMatrix();
        int clipTop = Math.clamp(top(), 0, height), clipBottom = Math.clamp(bottom(), clipTop, height);
        g.enableScissor(0, clipTop, width, clipBottom);
        for (var label : labels) {
            int line = label.y(); for (var text : font.split(label.text(), contentWidth())) { g.text(font, text, left(), line, label.color(), false); line += font.lineHeight + 2; }
        }
        g.disableScissor();
        if (activePage != null) activePage.extractContent(g, x, y);
        if (ClientSetupSnapshotState.available() != null) net.methanium.veiled.client.diagnostics.ClientUiOpening.content(this);
        int lineY = statusTop;
        for (var line : font.split(status, contentWidth())) {
            if (lineY >= 0 && lineY + font.lineHeight <= height) g.text(font, line, left(), lineY, 0xFFFFFF77, false);
            lineY += font.lineHeight + 2;
        }
    }
    private Component status(SetupSnapshotPayload snapshot) {
        var setupPhase = ClientSetupOperations.phase();
        if (setupPhase == ClientSetupOperations.Phase.WAITING_FOR_ACKNOWLEDGEMENT)
            return Component.translatable("screen.veiled.setup.operation_pending");
        if (setupPhase == ClientSetupOperations.Phase.WAITING_FOR_SNAPSHOT || !ClientSetupSnapshotState.revisionsCurrent()) return ClientSetupRecovery.error() == null
            ? Component.translatable("screen.veiled.setup.synchronizing")
            : ClientSetupRecovery.error().copy().append(" · ").append(Component.translatable("screen.veiled.setup.retrying"));
        if (model.error() != null) return model.error();
        var blocked = model.startBlock(snapshot);
        return blocked == null ? Component.translatable("screen.veiled.setup.configuration_ready") : blocked;
    }
    @Override public void removed() {
        if (activePage != null) activePage.unmount();
    }

    @Override public void onClose() { if (RoomNavigation.required()) RoomNavigation.openRoot(); else minecraft.gui.setScreen(null); }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (virtualHeight > height && (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP
                || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN)) {
            pageScroll.scrollTo(pageScroll.offset() + (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP ? -height : height), virtualHeight, height);
            rebuildWidgets();
            return true;
        }
        if (minecraft.options.keyInventory.matches(event)) {
            if (getFocused() instanceof EditBox field) return field.keyPressed(event);
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }
}
