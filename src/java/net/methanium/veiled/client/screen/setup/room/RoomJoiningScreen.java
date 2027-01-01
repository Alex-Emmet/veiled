package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.hosting.HostOpeningScreen;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;

final class RoomJoiningScreen extends Screen {
    private record WaitingTarget(ClientRoomSession.Token token, Connection connection) {}

    RoomJoiningScreen() { super(Component.translatable("connect.joining")); }

    @Override protected void init() {
        var listener = Minecraft.getInstance().getConnection();
        var connection = listener == null ? null : listener.getConnection();
        var token = connection == null ? null : ClientRoomSession.token(connection);
        var target = token == null ? null : new WaitingTarget(token, connection);
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> cancelWaiting(target))
            .bounds(width / 2 - 100, height / 2 + 24, 200, 20).build());
    }

    private void cancelWaiting(WaitingTarget target) {
        if (HostOpeningScreen.covers(this) || target == null || !ClientRoomSession.owns(target.token(), target.connection())
                || ClientRoomSession.phase() != ClientRoomSession.Phase.AWAITING_ROOM) return;
        RoomExitActions.leave(Component.translatable("screen.veiled.room.join_cancelled"));
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        graphics.centeredText(font, getTitle(), width / 2, height / 2, 0xFFFFFFFF);
        super.extractRenderState(graphics, x, y, delta);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }
}
