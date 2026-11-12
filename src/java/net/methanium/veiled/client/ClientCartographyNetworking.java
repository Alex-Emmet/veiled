package net.methanium.veiled.client;

import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.methanium.veiled.network.CartographyCodec;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.payload.setup.*;
import net.methanium.veiled.world.WorldIoExecutor;
import net.minecraft.client.Minecraft;

public final class ClientCartographyNetworking {
    private static final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Cartography", 2);
    private ClientCartographyNetworking() {}
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.spatial.LiveCartographyManifestPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientLiveCartographyState.receive(payload)));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.spatial.LiveCartographyFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientLiveCartographyState.fragment(payload)));
        ClientPlayNetworking.registerGlobalReceiver(WorldBrushStatePayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientWorldBrushState.receive(payload)));
        ClientPlayNetworking.registerGlobalReceiver(CartographyManifestPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientCartographyState.receive(payload)));
        ClientPlayNetworking.registerGlobalReceiver(CartographyFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientCartographyState.fragment(payload)));
        ClientPlayNetworking.registerGlobalReceiver(CartographyUnavailablePayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientCartographyState.unavailable(payload.matchId())));
        ClientPlayNetworking.registerGlobalReceiver(CartographyEditorSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.cartographySnapshot(payload)));
        ClientPlayNetworking.registerGlobalReceiver(CartographyEditorFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.cartographyFragment(payload)));
        ClientPlayNetworking.registerGlobalReceiver(CartographyEditorDeltaPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.cartographyDelta(payload)));
        ClientPlayNetworking.registerGlobalReceiver(CartographyEditorAckPayload.TYPE,
            (payload, context) -> context.client().execute(() -> CartographyEditClient.acknowledge(payload)));
        ClientTickEvents.END_CLIENT_TICK.register(client -> { ClientCartographyState.tick(); ClientLiveCartographyState.tick(); ClientMapEditorState.tickCartography(); });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            worker.terminate(); net.methanium.veiled.client.screen.MapCanvasRenderer.clearTextures();
        });
    }

    static void decodeCompleted(net.methanium.veiled.network.CartographyFragmentAssembler transfer,
            BiConsumer<CartographyDefinition, Throwable> complete) {
        worker.supply(() -> CartographyCodec.decode(transfer.finish()))
            .whenComplete((book, failure) -> Minecraft.getInstance().execute(() -> complete.accept(book, failure)));
    }
}
