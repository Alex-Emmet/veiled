package net.methanium.veiled.network.boundary;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.spatial.BoundaryManifestPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPagePayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryProtocolV2Payload;
import net.methanium.veiled.network.payload.spatial.BoundaryProtocolPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryResyncPayload;
import net.methanium.veiled.server.ServerRuntime;

public final class BoundaryNetworking {
    private BoundaryNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.clientboundConfiguration().register(BoundaryProtocolPayload.TYPE, BoundaryProtocolPayload.CODEC);
        PayloadTypeRegistry.clientboundConfiguration().register(BoundaryProtocolV2Payload.TYPE, BoundaryProtocolV2Payload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(BoundaryManifestPayload.TYPE, BoundaryManifestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(BoundaryPagePayload.TYPE, BoundaryPagePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(BoundaryPayload.TYPE, BoundaryPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(BoundaryResyncPayload.TYPE, BoundaryResyncPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(BoundaryResyncPayload.TYPE, (payload, context) -> {
            var server = context.server();
            var player = context.player();
            Runnable apply = () -> {
                if (server.getPlayerList().getPlayer(player.getUUID()) != player) return;
                var manager = ServerRuntime.find(server);
                if (manager != null) manager.boundaries().requestResync(player, payload);
            };
            if (server.isSameThread()) apply.run();
            else server.execute(apply);
        });
    }
}
