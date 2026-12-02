package net.methanium.veiled.network.recap;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.recap.ServerRecapDelivery;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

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
        PayloadTypeRegistry.clientboundPlay().register(RecapArchiveManifestPayload.TYPE, RecapArchiveManifestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RecapArchivePagePayload.TYPE, RecapArchivePagePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestRecapPagePayload.TYPE, RequestRecapPagePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestRecapPayload.TYPE, RequestRecapPayload.CODEC);
    }
    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(RequestMatchEndContentPayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.find(context.server());
            if (manager != null && context.server().getPlayerList().getPlayer(context.player().getUUID()) == context.player())
                manager.recaps().requestLiveContent(context.player(), payload);
        });
        registerDelivery(RequestRecapPayload.TYPE, ServerRecapDelivery::request);
        registerDelivery(RequestRecapPagePayload.TYPE, ServerRecapDelivery::requestPage);
    }

    private static <T extends CustomPacketPayload> void registerDelivery(
            CustomPacketPayload.Type<T> type, RecapDelivery<T> delivery) {
        ServerPlayNetworking.registerGlobalReceiver(type, (payload, context) ->
            context.server().execute(() -> {
                var manager = ServerRuntime.find(context.server());
                if (manager != null && context.server().getPlayerList().getPlayer(context.player().getUUID()) == context.player()) {
                    delivery.receive(manager.recaps(), context.player(), payload);
                }
            }));
    }

    @FunctionalInterface
    private interface RecapDelivery<T> {
        void receive(ServerRecapDelivery delivery, net.minecraft.server.level.ServerPlayer player, T payload);
    }
}
