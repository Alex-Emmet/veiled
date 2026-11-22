package net.methanium.veiled.network.receiver.setup;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.setup.room.LobbyActionPayload;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload;
import net.methanium.veiled.server.ServerRuntime;

final class LobbyAdministrationNetworking {
    private LobbyAdministrationNetworking() {}

    static void registerTypes() {
        LobbyReleaseBrowserNetworking.registerTypes();
        PayloadTypeRegistry.serverboundPlay().register(LobbyActionPayload.TYPE, LobbyActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LobbyActionResultPayload.TYPE, LobbyActionResultPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LobbyActionResultPayload.Acknowledge.TYPE, LobbyActionResultPayload.Acknowledge.CODEC);
    }

    static void registerServer() {
        LobbyReleaseBrowserNetworking.registerServer();
        ServerPlayNetworking.registerGlobalReceiver(LobbyActionPayload.TYPE, (request, context) -> {
            var room = ServerRuntime.get(context.server()).roomPresence();
            var result = room.lobbyAdministration().execute(context.player(), request);
            if (result == null) return;
            ServerPlayNetworking.send(context.player(), result);
            if (result.status() == LobbyActionResultPayload.Status.ACCEPTED
                    || result.status() == LobbyActionResultPayload.Status.STALE_CONTEXT) {
                room.refreshLobbyStatus(context.player());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(LobbyActionResultPayload.Acknowledge.TYPE, (request, context) ->
            ServerRuntime.get(context.server()).roomPresence().lobbyAdministration().acknowledge(context.player(), request));
    }
}
