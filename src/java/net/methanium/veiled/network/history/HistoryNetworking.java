package net.methanium.veiled.network.history;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
import net.methanium.veiled.server.match.MinecraftMatchHost;

public final class HistoryNetworking {
    private HistoryNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(HistoryRequestPayload.TYPE, HistoryRequestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(HistoryPagePayload.TYPE, HistoryPagePayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(HistoryRequestPayload.TYPE, (request, context) -> {
            var manager = ServerRuntime.get(context.server());
            var player = context.player();
            var session = manager.session();
            if (session == null || !(session.host() instanceof MinecraftMatchHost host)
                    || !manager.participantNetwork().admit(context.server(), player, Traffic.READ)) return;
            var response = host.viewPublisher().readHistory(player, request);
            if (response != null) ServerPlayNetworking.send(player, response);
        });
    }
}
