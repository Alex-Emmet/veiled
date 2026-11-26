package net.methanium.veiled.network.receiver.mapeditor;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import net.fabricmc.fabric.api.networking.v1.*;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.*;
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
