package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.hosting.HostOpeningScreen;
import net.methanium.veiled.client.hosting.PrivateHosting;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class RoomExitActions {
    private RoomExitActions() {}

    static void leave(Component reason) {
        var client = Minecraft.getInstance();
        var listener = client.getConnection();
        var token = listener == null ? null : ClientRoomSession.token(listener.getConnection());
        if (token == null || !ClientRoomSession.owns(token, listener.getConnection())) return;
        var host = PrivateHosting.host();
        boolean hosting = host != null && host.ownsCurrentClientSession() && client.getSingleplayerServer() != null;
        HostOpeningScreen.forget();
        ClientRoomSession.beginClosing(token);
        if (hosting) host.close();
        else client.disconnectFromWorld(reason);
    }
}
