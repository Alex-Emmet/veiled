package net.methanium.veiled.network;

import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.cartography.CartographyLimits;
import net.methanium.veiled.map.cartography.EditorOperationHistory;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.payload.setup.*;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.server.level.ServerPlayer;

public final class CartographyNetworking {
    private static final class Delivery {
        final ServerPlayer player;
        final UUID session;
        final long revision;
        final byte[] bytes;
        final String hash;
        int next;
        Delivery(ServerPlayer player, UUID session, long revision, byte[] bytes) {
            this.player = player; this.session = session; this.revision = revision; this.bytes = bytes;
            hash = CartographyCodec.hash(bytes);
        }
    }
    private static final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    private record Request(UUID session, long revision, long tick) {}
    private static final Map<UUID, Request> requestedAt = new HashMap<>();
    private record Operations(UUID session, EditorOperationHistory history) {}
    private static final Map<UUID, Operations> operations = new HashMap<>();
    static EditorOperationHistory operations(UUID player, UUID session) {
        var entry = operations.get(player);
        if (entry == null || !entry.session().equals(session)) {
            entry = new Operations(session, new EditorOperationHistory());
            operations.put(player, entry);
        }
        return entry.history();
    }
    private CartographyNetworking() {}

    public static void registerTypes() {
        var client = PayloadTypeRegistry.clientboundPlay();
        client.register(CartographyManifestPayload.TYPE, CartographyManifestPayload.CODEC);
        client.register(CartographyFragmentPayload.TYPE, CartographyFragmentPayload.CODEC);
        client.register(CartographyUnavailablePayload.TYPE, CartographyUnavailablePayload.CODEC);
        client.register(CartographyEditorSnapshotPayload.TYPE, CartographyEditorSnapshotPayload.CODEC);
        client.register(CartographyEditorFragmentPayload.TYPE, CartographyEditorFragmentPayload.CODEC);
        client.register(CartographyEditorDeltaPayload.TYPE, CartographyEditorDeltaPayload.CODEC);
        client.register(CartographyEditorAckPayload.TYPE, CartographyEditorAckPayload.CODEC);
        client.register(WorldBrushStatePayload.TYPE, WorldBrushStatePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CartographyRequestPayload.TYPE, CartographyRequestPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CartographyEditorSnapshotRequestPayload.TYPE, CartographyEditorSnapshotRequestPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(CartographyRequestPayload.TYPE, (payload, context) ->
            ServerRuntime.get(context.server()).requestCartography(context.player().getUUID(), payload.matchId(), payload.hash()));
        ServerPlayNetworking.registerGlobalReceiver(CartographyEditorSnapshotRequestPayload.TYPE, (payload, context) -> {
            var player = context.player();
            if (!VeiledPermissions.canAdminister(player.createCommandSourceStack())) return;
            var editor = ServerRuntime.get(context.server()).mapAdmin();
            var status = editor.status(player.getUUID());
            if (status == null || !status.sessionId().equals(payload.sessionId())) return;
            if (payload.operationId() != null) {
                var outcome = operations(player.getUUID(), payload.sessionId()).recover(payload.operationId(), status.draftRevision());
                editor.publishWorkspaceChanged(editor.workspaceFor(player.getUUID()));
                ServerPlayNetworking.send(player, new CartographyEditorAckPayload(payload.sessionId(), payload.operationId(),
                    payload.revision(), outcome.revision(), outcome.accepted()));
            } else if (status.cartographyRevision() != payload.revision()) return;
            long now = context.server().getTickCount();
            var previous = requestedAt.get(player.getUUID());
            if (previous != null && previous.session().equals(payload.sessionId()) && previous.revision() == payload.revision()
                    && now - previous.tick() < 10) return;
            requestedAt.put(player.getUUID(), new Request(payload.sessionId(), payload.revision(), now));
            if (status.definition().cartography() == null) return;
            try {
                var delivery = new Delivery(player, payload.sessionId(), status.cartographyRevision(), CartographyCodec.encode(status.definition().cartography()));
                deliveries.put(player.getUUID(), delivery);
                int fragments = (delivery.bytes.length + CartographyLimits.FRAGMENT_BYTES - 1) / CartographyLimits.FRAGMENT_BYTES;
                ServerPlayNetworking.send(player, new CartographyEditorSnapshotPayload(delivery.session, delivery.revision,
                    delivery.hash, delivery.bytes.length, fragments));
            } catch (RuntimeException failure) {
                VeiledNetworking.sendFailure(player, "map_editor_action", new net.methanium.veiled.server.diagnostic.OperationContext(
                    "error.veiled.operation.action", List.of("cartography")), failure);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var iterator = deliveries.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next(); var delivery = entry.getValue();
                var status = ServerRuntime.get(server).mapAdmin().status(entry.getKey());
                if (server.getPlayerList().getPlayer(entry.getKey()) != delivery.player || status == null
                        || !status.sessionId().equals(delivery.session) || status.cartographyRevision() != delivery.revision) { iterator.remove(); continue; }
                ServerRuntime.get(server).assetSendScheduler().offer(delivery, delivery.player,
                    () -> Math.min(CartographyLimits.FRAGMENT_BYTES, delivery.bytes.length - delivery.next * CartographyLimits.FRAGMENT_BYTES) + 512, () -> {
                    var current = ServerRuntime.get(server).mapAdmin().status(delivery.player.getUUID());
                    if (deliveries.get(delivery.player.getUUID()) != delivery || current == null
                            || !current.sessionId().equals(delivery.session) || current.cartographyRevision() != delivery.revision) return false;
                    int offset = delivery.next * CartographyLimits.FRAGMENT_BYTES;
                    ServerPlayNetworking.send(delivery.player, new CartographyEditorFragmentPayload(delivery.session, delivery.revision,
                        delivery.hash, delivery.next, Arrays.copyOfRange(delivery.bytes, offset,
                            Math.min(delivery.bytes.length, offset + CartographyLimits.FRAGMENT_BYTES))));
                    if (++delivery.next * CartographyLimits.FRAGMENT_BYTES < delivery.bytes.length) return true;
                    deliveries.remove(delivery.player.getUUID(), delivery);
                    return false;
                });
            }
            requestedAt.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
            operations.keySet().removeIf(id -> !ServerRuntime.get(server).mapAdmin().hasActiveSession(id));
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> { deliveries.clear(); requestedAt.clear(); operations.clear(); });
    }
}
