package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.infrastructure.voice.ClientVoiceStatusBridge;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RoomPresenceScreen extends VeiledSubScreen {
    @Override public void refreshFromView() { rebuildWidgets(); }
    private Button ready;
    private int page;
    private long seenRevision = -1;
    @Override public void tick() {
        var room = ClientRoomState.view();
        if (room != null && room.roomRevision() != seenRevision) { seenRevision = room.roomRevision(); rebuildWidgets(); }
    }
    RoomPresenceScreen(Screen back) { super(back, Component.translatable("screen.veiled.room.presence")); }
    private int pageSize() { return Math.max(1, (height - 90) / 36); }
    @Override protected void init() {
        ready = null;
        var room = ClientRoomState.view();
        if (room != null && minecraft.player != null) {
            var own = room.players().stream().filter(p -> p.playerId().equals(minecraft.player.getUUID())).findFirst().orElse(null);
            if (own != null) {
                ready = addRenderableWidget(Button.builder(Component.translatable(ClientRoomState.readyPending()?"screen.veiled.room.retry_ready":own.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY ? "screen.veiled.room.not_ready" : "screen.veiled.room.ready"), ignored ->
                { ClientRoomState.setReady(own.readiness() != net.methanium.veiled.network.view.setup.room.ReadyState.READY); rebuildWidgets(); })
                .bounds(width / 2 - 70, 22, 140, 20).build());
                ready.active = own.maySetReady();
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
        page = Math.min(page, Math.max(0, (room.players().size() - 1) / pageSize()));
        int top = 50;
        for (var p : room.players().stream().skip((long) page * pageSize()).limit(pageSize()).toList()) {
            g.text(font, p.name(), 12, top, 0xFFFFFFFF, false);
            var state = Component.translatable("screen.veiled.room.participation." + p.state().name().toLowerCase(java.util.Locale.ROOT));
            state.append(" · ").append(Component.translatable("screen.veiled.room.voice." + (!p.online() ? "disconnected" : p.presence() == net.methanium.veiled.network.view.setup.room.LobbyPresence.PRIVATE_WAITING
                ? ClientVoiceStatusBridge.remoteState(p.playerId()) : "match")));
            state.append(" · ").append(Component.translatable(p.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY ? "screen.veiled.room.ready" : "screen.veiled.room.not_ready"));
            g.text(font, font.plainSubstrByWidth(state.getString(), width - 24), 12, top + 12, 0xFFAAAAAA, false); top += 36;
        }
    }
}
