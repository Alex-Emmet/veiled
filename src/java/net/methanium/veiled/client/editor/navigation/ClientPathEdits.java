package net.methanium.veiled.client.editor.navigation;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.authoring.MapEditorAction.PathEdit;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Ack;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Request;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Status;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;

final class ClientPathEdits {
    private static final int MAX_PENDING = 32;
    private static final long RETRY_NANOS = 4_000_000_000L;

    private record Key(UUID user, String server, String map) {}

    private static final class Pending {
        private final MapEditorActionPayload edit;
        private final long expected;
        private final long generation;
        private long retryAt;
        private UUID sentSession;
        private Ack receipt;

        private Pending(MapEditorActionPayload edit, long expected, long generation) {
            this.edit = edit;
            this.expected = expected;
            this.generation = generation;
        }
    }

    private final Map<Key, Pending> pending = new HashMap<>();

    boolean pending(Minecraft client, MapEditorView view) {
        return view != null && view.pathSource().windowed() && pending.containsKey(key(client, view));
    }

    void submit(Minecraft client, MapEditorView view, PathEdit action, long generation) {
        var key = key(client, view);
        if (key == null || !ClientPlayNetworking.canSend(Request.TYPE)) {
            client.player.sendSystemMessage(Component.translatable("error.veiled.map.path_edit_protocol"));
            return;
        }
        if (pending.containsKey(key)) return;
        if (pending.size() >= MAX_PENDING) {
            client.player.sendSystemMessage(Component.translatable("error.veiled.map.path_edit_pending_limit"));
            return;
        }
        var edit = new MapEditorActionPayload(view.sessionId(), view.draftRevision(), UUID.randomUUID(), action);
        var operation = new Pending(edit, view.pathSource().repositoryRevision(), generation);
        pending.put(key, operation);
        send(view, operation);
    }

    void acknowledge(Minecraft client, MapEditorView view, Ack ack) {
        var operation = pending.get(key(client, view));
        if (operation == null || !view.sessionId().equals(ack.session()) || !ack.session().equals(operation.sentSession)
                || !ack.operation().equals(operation.edit.operationId()) || ack.expected() != operation.expected) return;
        if (ack.status() == Status.UNKNOWN || ack.status() == Status.BUSY || ack.status() == Status.STALE_SESSION) return;
        if (operation.receipt == null) {
            operation.receipt = ack;
            if (ack.status() == Status.APPLIED) {
                client.player.sendSystemMessage(Component.translatable("command.veiled.maps.path_edit_saved", ack.committed()));
            }
        }
    }

    void tick(Minecraft client, MapEditorView view, PathEditorState state) {
        var key = key(client, view);
        var operation = pending.get(key);
        if (operation == null || !view.pathSource().windowed()) return;

        if (operation.receipt == null) {
            if (ClientPlayNetworking.canSend(Request.TYPE)
                    && (!view.sessionId().equals(operation.sentSession) || System.nanoTime() >= operation.retryAt)) {
                send(view, operation);
            }
            return;
        }

        var receipt = operation.receipt;
        if (receipt.status() == Status.APPLIED) {
            if (view.pathSource().repositoryRevision() < receipt.committed() || ClientPathSource.source(view) == null) return;
            if (view.sessionId().equals(operation.edit.sessionId())) state.accepted(operation.edit.action(), operation.generation);
        } else {
            var status = receipt.status().name().toLowerCase(java.util.Locale.ROOT);
            client.player.sendSystemMessage(Component.translatable("error.veiled.map.path_edit_" + status));
        }
        pending.remove(key);
    }

    private static void send(MapEditorView view, Pending operation) {
        boolean lookupOnly = !view.sessionId().equals(operation.edit.sessionId());
        var request = lookupOnly ? new MapEditorActionPayload(view.sessionId(), operation.edit.revision(),
            operation.edit.operationId(), operation.edit.action()) : operation.edit;
        operation.sentSession = view.sessionId();
        operation.retryAt = System.nanoTime() + RETRY_NANOS;
        ClientPlayNetworking.send(new Request(view.mapId(), operation.expected, lookupOnly, request));
    }

    private static Key key(Minecraft client, MapEditorView view) {
        if (client == null || view == null || client.player == null || client.getConnection() == null) return null;
        var integrated = client.getSingleplayerServer();
        String server;
        if (integrated != null) {
            server = "local:" + integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        } else {
            var data = client.getCurrentServer();
            if (data == null) return null;
            server = "remote:" + data.ip;
        }
        return new Key(client.getUser().getProfileId(), server, view.mapId());
    }
}
