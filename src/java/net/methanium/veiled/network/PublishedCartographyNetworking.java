package net.methanium.veiled.network;

import net.fabricmc.fabric.api.networking.v1.*;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.*;
import net.methanium.veiled.server.ServerRuntime;

public final class PublishedCartographyNetworking {
    private PublishedCartographyNetworking() {}
    public static void registerTypes() {
        PayloadTypeRegistry.clientboundPlay().register(Catalogue.TYPE, Catalogue.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Manifest.TYPE, Manifest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Fragment.TYPE, Fragment.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Failure.TYPE, Failure.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Cancel.TYPE, Cancel.CODEC);
    }
    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).requestPublishedCartography(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(Cancel.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).cancelPublishedCartography(context.player(), payload));
    }
}
