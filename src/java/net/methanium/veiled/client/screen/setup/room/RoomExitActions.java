package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.hosting.HostController;
import net.methanium.veiled.client.hosting.PrivateHosting;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import java.util.UUID;

final class RoomExitActions {
    private record Target(ClientRoomSession.Token token, UUID epoch, Connection connection, HostController host) {}
    private RoomExitActions() {}

    private static HostController ownedHost() {
        var client = Minecraft.getInstance();
        var room = ClientRoomState.view();
        var host = PrivateHosting.host();
        return room != null && room.capabilities().manageSharing() && host != null
            && host.state() == HostController.State.RUNNING && host.ownsCurrentClientSession()
            && client.getSingleplayerServer() == host.server() ? host : null;
    }

    private static boolean current(Target target) {
        var room = ClientRoomState.view();
        return target != null && room != null && target.epoch().equals(room.roomEpoch())
            && ClientRoomSession.owns(target.token(), target.connection()) && ownedHost() == target.host();
    }

    static void open(PrivateRoomScreen root) {
        var client = Minecraft.getInstance();
        var room = ClientRoomState.view();
        var listener = client.getConnection();
        if (!RoomNavigation.required() || RoomNavigation.root() != root || room == null || listener == null) return;
        var connection = listener.getConnection();
        var token = ClientRoomSession.token(connection);
        if (token == null) return;
        var target = new Target(token, room.roomEpoch(), connection, ownedHost());
        var title = Component.translatable(target.host() == null ? "screen.veiled.room.exit" : "screen.veiled.room.stop_hosting");
        client.gui.setScreen(RoomNavigation.roomChild(root, new ConfirmScreen(confirmed -> {
            if (!current(target)) return;
            if (!confirmed) {
                if (RoomNavigation.required()) client.gui.setScreen(root);
                return;
            }
            ClientRoomSession.beginClosing(target.token());
            if (target.host() != null) target.host().close();
            else client.disconnectFromWorld(Component.translatable("screen.veiled.room.exit"));
        }, title, Component.translatable(target.host() == null ? "screen.veiled.room.exit_confirm" : "screen.veiled.room.stop_confirm"))));
    }
}
