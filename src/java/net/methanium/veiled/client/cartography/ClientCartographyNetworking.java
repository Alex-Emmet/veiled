package net.methanium.veiled.client.cartography;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.client.*;

import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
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
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.client.Minecraft;

public final class ClientCartographyNetworking {
    private static final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Cartography", 2);
    private ClientCartographyNetworking() {}
    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.spatial.LiveCartographyManifestPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientLiveCartographyState.receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.spatial.LiveCartographyFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientLiveCartographyState.fragment(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(WorldBrushStatePayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientWorldBrushState.receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(CartographyManifestPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientCartographyState.receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(CartographyFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientCartographyState.fragment(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(CartographyUnavailablePayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientCartographyState.unavailable(payload.matchId())));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(CartographyEditorSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.cartographySnapshot(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(CartographyEditorFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.cartographyFragment(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(CartographyEditorDeltaPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.cartographyDelta(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(CartographyEditorAckPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                CartographyEditClient.acknowledge(payload);
                net.methanium.veiled.client.editor.navigation.PathEditorTool.acknowledge(payload);
            }));
        ClientTickEvents.END_CLIENT_TICK.register(client -> { ClientCartographyState.tick(); ClientLiveCartographyState.tick(); ClientMapEditorState.tickCartography(); });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            worker.terminate(); net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer.clearTextures();
        });
    }

    public static void decodeCompleted(net.methanium.veiled.network.codec.cartography.CartographyFragmentAssembler transfer,
            BiConsumer<CartographyDefinition, Throwable> complete) {
        worker.supply(() -> CartographyCodec.decode(transfer.finish()))
            .whenComplete((book, failure) -> Minecraft.getInstance().execute(() -> complete.accept(book, failure)));
    }
}
