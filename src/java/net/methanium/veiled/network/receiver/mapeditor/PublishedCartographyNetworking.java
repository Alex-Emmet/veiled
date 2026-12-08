package net.methanium.veiled.network.receiver.mapeditor;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.Cancel;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.Catalogue;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.CatalogueAck;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.CatalogueCancel;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.CatalogueRequest;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.Failure;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.Request;
import net.methanium.veiled.server.ServerRuntime;

public final class PublishedCartographyNetworking {
    private PublishedCartographyNetworking() {}
    public static void registerTypes() {
        PayloadTypeRegistry.clientboundPlay().register(Catalogue.TYPE, Catalogue.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Failure.TYPE, Failure.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CatalogueRequest.TYPE, CatalogueRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CatalogueCancel.TYPE, CatalogueCancel.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CatalogueAck.TYPE, CatalogueAck.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Cancel.TYPE, Cancel.CODEC);
    }
    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).publishedCartography().request(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(CatalogueAck.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).publishedCartography().acknowledge(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(CatalogueRequest.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).publishedCartography().catalogue(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(CatalogueCancel.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).publishedCartography().cancelCatalogue(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(Cancel.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).publishedCartography().cancel(context.player(), payload));
    }
}
