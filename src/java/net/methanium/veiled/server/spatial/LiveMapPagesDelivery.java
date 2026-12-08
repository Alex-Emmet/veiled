package net.methanium.veiled.server.spatial;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.cartography.model.MapPageResolver;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.*;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class LiveMapPagesDelivery {
    private static final byte[] FAILED = new byte[0];

    private final MinecraftServer server;
    private final SpatialContextView context;
    private final CartographyDefinition source;
    private final Supplier<AutoCloseable> retainSource;
    private final SpatialTransfers<Recipient> recipients;
    private final UUID document = UUID.randomUUID();
    private WorldIoExecutor.Submission<byte[]> rootWork;
    private byte[] root;
    private final LiveMapDiagnostics diagnostics = new LiveMapDiagnostics();
    private boolean closed;

    private static final class Recipient extends SpatialTransfers.Recipient {
        final LiveMapPageRequest page = new LiveMapPageRequest();

        Recipient(ServerPlayer player, long sequence) {
            super(player, sequence);
        }

        @Override void retired() {
            page.cancel();
        }
    }

    public LiveMapPagesDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context,
            CartographyDefinition source) {
        this(server, contexts, context, source, null);
    }

    public LiveMapPagesDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context,
            CartographyDefinition source, Supplier<AutoCloseable> retainSource) {
        this.server = server;
        this.context = context;
        this.source = source;
        this.retainSource = retainSource;
        recipients = new SpatialTransfers<>(server, contexts, context, Recipient::new);
    }

    public void tick(Collection<ServerPlayer> players) {
        if (closed) return;
        if (source != null && !players.isEmpty() && root == null) prepareRoot();

        recipients.update(players, root != null && root.length != 0, this::offerRoot);
        var scheduler = ServerRuntime.get(server).assetSendScheduler();
        for (var recipient : recipients.active()) {
            recipient.page.offer(scheduler, recipient, recipient.player, () -> recipients.canPublish(recipient));
        }
    }

    private void prepareRoot() {
        if (rootWork == null) {
            retainUntilWorkerReturns(() -> {
                var work = CartographyEncoding.viewport(server).submit(() -> LiveMapPagesCodec.root(source));
                if (work.admitted()) rootWork = work;
                return work.workerFinished();
            });
            return;
        }
        if (!rootWork.workerFinished().isDone()) return;
        try {
            root = rootWork.completion().join();
        } catch (CompletionException failure) {
            Veiled.LOGGER.warn("Unable to read live map metadata for {}", context.mapId(), failure);
            root = FAILED;
        }
        rootWork = null;
    }

    private Scope scope(Recipient recipient) {
        return new Scope(context.id().value(), recipient.sequence, context.metadataRevision(), document);
    }

    private void offerRoot(Recipient recipient) {
        if (recipient.manifestSent || !recipients.canPublish(recipient)
                || !ServerPlayNetworking.canSend(recipient.player, Root.TYPE)
                || !ServerPlayNetworking.canSend(recipient.player, Reply.TYPE)) return;

        ServerRuntime.get(server).assetSendScheduler().offer(recipient, recipient.player, () -> root.length + 512, sender -> {
            if (!recipients.canPublish(recipient)) return false;
            sender.send(new Root(scope(recipient), root));
            recipient.manifestSent = true;
            return false;
        });
    }

    public void request(ServerPlayer player, Request request) {
        if (closed) return;
        var scope = request.scope();
        var recipient = recipients.requestRecipient(player, scope.context(), scope.sequence());
        if (recipient == null || !scope.equals(scope(recipient)) || !ServerPlayNetworking.canSend(player, Reply.TYPE)) return;
        if (!recipient.page.canAdmit(server.getTickCount())) return;
        var page = request.query() instanceof Diagnostics ? null : source.page(request.page());
        if (page == null && !(request.query() instanceof Diagnostics)) return;

        var cancellation = new IoCancellation();
        Supplier<byte[]> task = switch (request.query()) {
            case Headers headers -> () -> LiveMapPagesCodec.headers(source, headers);
            case Header header -> () -> LiveMapPagesCodec.header(source, header);
            case Raster raster -> () -> LiveMapPagesCodec.raster(page, raster);
            case Overlay overlay -> () -> LiveMapPagesCodec.overlays(page, overlay);
            case HotspotHit hit -> () -> LiveMapPagesCodec.hotspotHit(page, hit);
            case Connections links -> () -> LiveMapPagesCodec.connections(source.indexedPages().connections(page.id(), links.offset(), links.limit()));
            case Location ignored -> {
                double x = player.getX(), y = player.getY(), z = player.getZ();
                yield () -> {
                    var presence = source.indexedPages().presence(page.id(), x, y, z);
                    var selected = MapPageResolver.resolveOnOpen(source, page.id(), x, y, z);
                    return LiveMapPagesCodec.location(new LiveMapPagesCodec.Location(selected, presence));
                };
            }
            case Diagnostics query -> () -> diagnostics.read(source, query, cancellation, false);
        };

        retainUntilWorkerReturns(() -> {
            var finished = recipient.page.submit(server, request, task::get,
                failure -> Veiled.LOGGER.warn("Unable to read live map page for {}", context.mapId(), failure), cancellation);
            diagnostics.retain(finished);
            return finished;
        });
    }

    private void retainUntilWorkerReturns(Supplier<CompletableFuture<Void>> submit) {
        if (retainSource == null) {
            var book = CartographyReadLease.retainDocument(source);
            try {
                submit.get().thenCompose(ignored -> book.retire()).whenComplete((ignored, failure) -> {
                    if (failure != null) Veiled.LOGGER.warn("Could not release live map archive for {}", context.mapId(), failure);
                });
            } catch (RuntimeException | Error failure) {
                book.retire();
                throw failure;
            }
            return;
        }

        var lease = retainSource.get();
        try {
            submit.get().whenComplete((ignored, returned) -> {
                try {
                    lease.close();
                } catch (Exception failure) {
                    Veiled.LOGGER.warn("Could not release live map archive for {}", context.mapId(), failure);
                }
            });
        } catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(lease, failure);
            throw failure;
        }
    }

    public void cancel(ServerPlayer player, Cancel cancel) {
        var scope = cancel.scope();
        var recipient = recipients.requestRecipient(player, scope.context(), scope.sequence());
        if (recipient != null && scope.equals(scope(recipient)) && recipient.page.cancel(cancel)) {
            ServerRuntime.get(server).assetSendScheduler().cancel(recipient);
        }
    }

    public CompletableFuture<Void> close() {
        if (!closed) {
            closed = true;
            for (var recipient : List.copyOf(recipients.active())) recipients.forget(recipient.player);
        }
        var roots = rootWork == null ? CompletableFuture.<Void>completedFuture(null) : rootWork.workerFinished();
        return CompletableFuture.allOf(diagnostics.retire(), roots);
    }

    public void forget(UUID player) { recipients.forget(player); }
    public void forget(ServerPlayer player) { recipients.forget(player); }
}
