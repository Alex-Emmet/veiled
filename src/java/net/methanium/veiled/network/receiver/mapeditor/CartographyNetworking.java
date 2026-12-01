package net.methanium.veiled.network.receiver.mapeditor;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.cartography.editing.CartographyDiagnosticPages;
import net.methanium.veiled.map.authoring.MapEditorStatus;
import net.methanium.veiled.map.cartography.editing.EditorOperationHistory;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.payload.cartography.CartographyEditorSnapshotRequestPayload;
import net.methanium.veiled.network.payload.cartography.CartographyFragmentPayload;
import net.methanium.veiled.network.payload.cartography.CartographyManifestPayload;
import net.methanium.veiled.network.payload.cartography.CartographyRequestPayload;
import net.methanium.veiled.network.payload.cartography.CartographyUnavailablePayload;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.ScopedRequest;
import net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.methanium.veiled.server.spatial.CartographyEncoding;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class CartographyNetworking {
    private record Operations(UUID session, EditorOperationHistory history) {}
    private record Read(ServerPlayer player, ScopedRequest request,
            WorldIoExecutor.CancellableSubmission<byte[]> work) {}

    private static final class EditorPages {
        final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Editor-Cartography", 16);
        final Map<UUID, Read> reads = new HashMap<>();
        final EditorCartographyQueryCodec.DocumentReads queries = new EditorCartographyQueryCodec.DocumentReads();
        final CartographyDiagnosticPages diagnostics = new CartographyDiagnosticPages();
    }

    private static final Map<MinecraftServer, EditorPages> servers = new IdentityHashMap<>();
    private static final Map<UUID, Operations> operations = new HashMap<>();

    private CartographyNetworking() {}

    static EditorOperationHistory operations(UUID player, UUID session) {
        var entry = operations.get(player);
        if (entry == null || !entry.session().equals(session)) {
            entry = new Operations(session, new EditorOperationHistory());
            operations.put(player, entry);
        }
        return entry.history();
    }

    public static WorldIoExecutor worker(MinecraftServer server) {
        return servers.computeIfAbsent(server, ignored -> new EditorPages()).worker;
    }

    public static void registerTypes() {
        var client = PayloadTypeRegistry.clientboundPlay();
        client.register(CartographyManifestPayload.TYPE, CartographyManifestPayload.CODEC);
        client.register(CartographyFragmentPayload.TYPE, CartographyFragmentPayload.CODEC);
        client.register(CartographyUnavailablePayload.TYPE, CartographyUnavailablePayload.CODEC);
        client.register(EditorCartographyPages.Reply.TYPE, EditorCartographyPages.Reply.CODEC);
        client.register(EditorCartographyQueries.Reply.TYPE, EditorCartographyQueries.Reply.CODEC);
        client.register(CartographyEditorAckPayload.TYPE, CartographyEditorAckPayload.CODEC);
        client.register(WorldBrushStatePayload.TYPE, WorldBrushStatePayload.CODEC);
        var server = PayloadTypeRegistry.serverboundPlay();
        server.register(CartographyRequestPayload.TYPE, CartographyRequestPayload.CODEC);
        server.register(EditorCartographyPages.Request.TYPE, EditorCartographyPages.Request.CODEC);
        server.register(EditorCartographyQueries.Request.TYPE, EditorCartographyQueries.Request.CODEC);
        server.register(CartographyEditorSnapshotRequestPayload.TYPE, CartographyEditorSnapshotRequestPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(EditorCartographyPages.Request.TYPE,
            (request, context) -> request(context.server(), context.player(), request));
        ServerPlayNetworking.registerGlobalReceiver(EditorCartographyQueries.Request.TYPE,
            (request, context) -> request(context.server(), context.player(), request));
        ServerPlayNetworking.registerGlobalReceiver(CartographyEditorSnapshotRequestPayload.TYPE,
            (request, context) -> recover(context.server(), context.player(), request));
        ServerTickEvents.END_SERVER_TICK.register(CartographyNetworking::publish);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            var pages = servers.remove(server);
            if (pages != null) net.methanium.veiled.server.lifecycle.DetachedStorageDrain.releaseAfterRetrying(
                "Editor cartography diagnostics", pages.worker.terminate(), pages.diagnostics);
            CartographyEncoding.stop(server);
            operations.clear();
        });
    }

    private static void recover(MinecraftServer server, ServerPlayer player, CartographyEditorSnapshotRequestPayload request) {
        if (request.operationId() == null) return;
        var status = status(server, player, request.sessionId());
        if (status == null) return;
        var id = player.getUUID();
        var history = operations(id, request.sessionId());
        if (history.pending(request.operationId())) return;
        var outcome = history.recover(request.operationId(), status.draftRevision());
        var editor = ServerRuntime.get(server).mapAdmin();
        editor.publishWorkspaceChanged(editor.workspaceFor(id));
        ServerPlayNetworking.send(player, new CartographyEditorAckPayload(request.sessionId(), request.operationId(),
            request.revision(), outcome.revision(), outcome.accepted()));
    }

    private static void request(MinecraftServer server, ServerPlayer player, ScopedRequest request) {
        var book = current(server, player, request);
        if (book == null || !ServerPlayNetworking.canSend(player, switch (request) {
            case EditorCartographyPages.Request ignored -> EditorCartographyPages.Reply.TYPE;
            case EditorCartographyQueries.Request ignored -> EditorCartographyQueries.Reply.TYPE;
        })) return;
        var pages = servers.computeIfAbsent(server, ignored -> new EditorPages());
        var id = player.getUUID();
        var previous = pages.reads.get(id);
        if (previous != null) {
            if (previous.player() == player && previous.request().equals(request)) return;
            pages.reads.remove(id);
            cancel(server, previous);
        }
        var workspace = ServerRuntime.get(server).mapAdmin().workspaceFor(player.getUUID());
        var document = workspace.document();
        var backing = document.retainCartographyBacking();
        var cancellation = new IoCancellation();
        var work = pages.worker.submitCancellable(() -> encode(pages, book, request, cancellation), cancellation::request);
        document.releaseCartographyAfter(backing, work.workerFinished());
        if (work.admitted()) pages.reads.put(id, new Read(player, request, work));
    }

    private static byte[] encode(EditorPages owner, CartographyDefinition book, ScopedRequest request, IoCancellation cancellation) {
        cancellation.check();
        return switch (request) {
            case EditorCartographyPages.Request pages -> pages.layer() == EditorCartographyPages.Layer.METADATA
                ? EditorCartographyPagesCodec.metadata(book, pages, scope -> owner.diagnostics.invalid(book, scope, cancellation::check))
                : EditorCartographyPagesCodec.write(book, pages);
            case EditorCartographyQueries.Request query -> EditorCartographyQueryCodec.write(owner.queries, book, query.page(), query.query());
        };
    }

    private static void publish(MinecraftServer server) {
        var runtime = ServerRuntime.get(server);
        operations.keySet().removeIf(id -> !runtime.mapAdmin().hasActiveSession(id));
        var pages = servers.get(server);
        if (pages == null) return;

        var iterator = pages.reads.values().iterator();
        while (iterator.hasNext()) {
            var read = iterator.next();
            var request = read.request();
            var player = read.player();
            if (current(server, player, request) == null) {
                iterator.remove();
                cancel(server, read);
                continue;
            }
            if (!read.work().workerFinished().isDone()) continue;

            var bytes = read.work().completion().exceptionally(failure -> new byte[0]).join();
            runtime.assetSendScheduler().offer(read, player, () -> bytes.length + 512, sender -> {
                if (!pages.reads.remove(player.getUUID(), read) || current(server, player, request) == null) return false;
                sender.send(switch (request) {
                    case EditorCartographyPages.Request rows -> new EditorCartographyPages.Reply(rows, bytes);
                    case EditorCartographyQueries.Request query -> new EditorCartographyQueries.Reply(query, bytes);
                });
                return false;
            });
        }
    }

    private static void cancel(MinecraftServer server, Read read) {
        read.work().cancel();
        ServerRuntime.get(server).assetSendScheduler().cancel(read);
    }

    private static CartographyDefinition current(MinecraftServer server, ServerPlayer player, ScopedRequest request) {
        if (!authorized(server, player)) return null;
        var workspace = ServerRuntime.get(server).mapAdmin().workspaceFor(player.getUUID());
        if (workspace == null || workspace.document().cartographyRevision() != request.revision()
                || workspace.participants().stream().noneMatch(session -> session.administrator().equals(player.getUUID())
                    && session.sessionId().equals(request.session()))) return null;
        return workspace.document().draft().cartography();
    }

    private static boolean authorized(MinecraftServer server, ServerPlayer player) {
        return server.getPlayerList().getPlayer(player.getUUID()) == player
            && VeiledPermissions.canAdminister(player.createCommandSourceStack());
    }

    private static MapEditorStatus status(MinecraftServer server, ServerPlayer player, UUID session) {
        if (!authorized(server, player)) return null;
        var status = ServerRuntime.get(server).mapAdmin().status(player.getUUID());
        return status != null && status.sessionId().equals(session) ? status : null;
    }
}
