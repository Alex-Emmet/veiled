package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RoomPresenceScreen extends VeiledSubScreen {
    @Override public void refreshFromView() { rebuildWidgets(); }
    private Button ready;
    private int page;
    private long seenRevision = -1;
    private long rosterUpdates = -1;
    @Override public void tick() {
        var room = ClientRoomState.view();
        if (room != null && (room.roomRevision() != seenRevision || ClientRoomState.rosterUpdates() != rosterUpdates)) {
            seenRevision = room.roomRevision();
            rosterUpdates = ClientRoomState.rosterUpdates();
            rebuildWidgets();
        }
    }
    RoomPresenceScreen(Screen back) { super(back, Component.translatable("screen.veiled.room.presence")); }
    private int pageSize() {
        return Math.clamp((height - 90) / 36, 1, net.methanium.veiled.network.codec.setup.RoomProtocolLimits.ROSTER_PAGE_SIZE);
    }
    @Override protected void init() {
        ready = null;
        var room = ClientRoomState.view();
        if (room != null && minecraft.player != null) {
            var own = room.player(minecraft.player.getUUID());
            if (own != null && own.maySetReady()) {
                ready = addRenderableWidget(Button.builder(Component.translatable(ClientRoomState.readyPending()?"screen.veiled.room.retry_ready":own.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY ? "screen.veiled.room.not_ready" : "screen.veiled.room.ready"), ignored ->
                { ClientRoomState.setReady(own.readiness() != net.methanium.veiled.network.view.setup.room.ReadyState.READY); rebuildWidgets(); })
                .bounds(width / 2 - 70, 22, 140, 20).build());
            }
        }
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { page = Math.max(0, page - 1); rebuildWidgets(); }).bounds(8, height - 26, 24, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { page++; rebuildWidgets(); }).bounds(width - 32, height - 26, 24, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack()).bounds(width / 2 - 60, height - 26, 120, 20).build());
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        var room = ClientRoomState.view(); if (room == null) return;
        if (ready != null && ready.visible) net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(this, "room.readiness", room.readyToken());
        page = Math.min(page, Math.max(0, (room.roster().size() - 1) / pageSize()));
        int top = 50;
        for (var p : ClientRoomState.rosterRows(page * pageSize(), pageSize())) {
            var lines = font.split(RoomPlayerRows.label(p, room.stage(), room.mode()), Math.max(1, width - 24));
            for (int i = 0; i < Math.min(3, lines.size()); i++) {
                g.text(font, lines.get(i), 12, top + i * (font.lineHeight + 2), 0xFFFFFFFF, false);
            }
            top += 36;
        }
    }
}
