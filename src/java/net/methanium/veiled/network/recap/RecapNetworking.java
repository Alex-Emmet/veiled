package net.methanium.veiled.network.recap;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.server.ServerRuntime;

public final class RecapNetworking {
    private RecapNetworking() {}
    public static void registerTypes() {
        PayloadTypeRegistry.clientboundPlay().register(MatchEndPayload.TYPE, MatchEndPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(MatchEndContentPayload.TYPE, MatchEndContentPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestMatchEndContentPayload.TYPE, RequestMatchEndContentPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RecapAvailablePayload.TYPE, RecapAvailablePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RecapManifestPayload.TYPE, RecapManifestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RecapFragmentPayload.TYPE, RecapFragmentPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RecapUnavailablePayload.TYPE, RecapUnavailablePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestRecapPayload.TYPE, RequestRecapPayload.CODEC);
    }
    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(RequestMatchEndContentPayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.find(context.server());
            if (manager != null && context.server().getPlayerList().getPlayer(context.player().getUUID()) == context.player())
                manager.recaps().requestLiveContent(context.player(), payload);
        });
        ServerPlayNetworking.registerGlobalReceiver(RequestRecapPayload.TYPE, (payload, context) ->
            context.server().execute(() -> {
                var manager = ServerRuntime.find(context.server());
                if (manager != null && context.server().getPlayerList().getPlayer(context.player().getUUID()) == context.player())
                    manager.recaps().request(context.player(), payload);
            }));
    }
}
