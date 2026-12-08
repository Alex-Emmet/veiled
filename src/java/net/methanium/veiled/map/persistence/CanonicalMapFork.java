package net.methanium.veiled.map.persistence;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.api.PublicationWorlds;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationProgress;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.runtime.RuntimeMap;

public final class CanonicalMapFork implements AutoCloseable {
    private final MapStorageCoordinator storage;
    private final MapStorageCoordinator.Reservation reservation;
    private final PublicationWorlds worlds;
    private final java.util.concurrent.Executor server;
    private final MapRepository repository;
    private final PublishedMatchSource selected;
    private final UUID workspace;
    private final UUID actor;
    private final String target;
    private final IoCancellation cancellation = new IoCancellation();
    private PublicationRepository.PublicationLease publication;
    private PathSourceRepository.View source;
    private PathSourceStorage.ForkRequest request;
    private PathSourceStorage.ForkReceipt receipt;
    private MapDefinition definition;
    private RuntimeMap runtime;
    private CompletableFuture<RuntimeMap> ready;
    private boolean closing;
    private boolean resumed;

    CanonicalMapFork(MapStorageCoordinator storage, PublicationWorlds worlds, java.util.concurrent.Executor server,
            MapRepository repository, PublishedMatchSource selected, String target, UUID workspace, UUID actor) {
        this(storage, worlds, server, repository, selected, target, workspace, actor, storage.reserve(target, target));
    }

    CanonicalMapFork(MapStorageCoordinator storage, PublicationWorlds worlds, java.util.concurrent.Executor server,
            MapRepository repository, PublishedMatchSource selected, String target, UUID workspace, UUID actor,
            MapStorageCoordinator.Reservation reservation) {
        storage.requireIdleOwner(reservation, target, target);
        this.storage = storage;
        this.worlds = worlds;
        this.server = server;
        this.repository = repository;
        this.selected = selected;
        this.target = target;
        this.workspace = workspace;
        this.actor = actor;
        this.reservation = reservation;
    }

    public CompletableFuture<RuntimeMap> create(Supplier<CompletableFuture<RuntimeMap>> materialize) {
        if (ready != null) throw new IllegalStateException("Fork creation already started");
        ready = storage.submit(reservation, () -> {
            publication = selected.repository().leasePublication(selected.publicationId());
            var revision = publication.checked().manifest().intent().source();
            if (!revision.mapId().equals(selected.sourceMap())) throw new java.io.IOException("Fork publication source identity differs");
            source = repository.pinPathSource(revision);
            request = new PathSourceStorage.ForkRequest(workspace, workspace, actor, target, selected.publicationId(), revision);
            resumed = repository.reserveFork(request);
            definition = CanonicalForkMetadata.create(target, selected.definition(), source, cancellation);
            return definition;
        }).thenComposeAsync(ignored -> {
            cancellation.check();
            return materialize.get();
        }, server).thenComposeAsync(created -> {
            runtime = created;
            cancellation.check();
            if (resumed && worlds.hasRuntimeTemplate(definition)) return CompletableFuture.completedFuture(null);
            return worlds.publishEditorWorldAsync(created, definition, PublicationProgress.NONE);
        }, server).thenCompose(ignored -> storage.submit(reservation, () -> {
            receipt = repository.persistFork(request, selected, cancellation);
            return receipt;
        })).thenApplyAsync(committed -> {
            try { repository.installFork(committed); }
            catch (java.io.IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
            return runtime;
        }, server);
        return ready.copy();
    }

    public RuntimeMap runtime() { return runtime; }

    public MapDefinition requireAdoption(RuntimeMap prepared, UUID expectedWorkspace) {
        if (closing || receipt == null || prepared != runtime || !workspace.equals(expectedWorkspace)
                || !receipt.request().equals(request) || !receipt.definition().id().equals(definition.id())
                || receipt.definition().revision() != definition.revision()
                || !repository.pathSourceHead(target).orElseThrow().equals(receipt.target())) {
            throw new IllegalStateException("Fork adoption no longer owns its committed target");
        }
        return receipt.definition();
    }

    public void cancel() { cancellation.request(); }

    @Override public void close() {
        if (closing) return;
        closing = true;
        if (ready == null) {
            reservation.close();
            return;
        }
        ready.handle((ignored, failure) -> {
            try {
                try {
                    if (source != null) source.close();
                } finally {
                    try {
                        if (publication != null) publication.close();
                    } finally {
                        if (receipt != null) receipt.close();
                    }
                }
            } finally {
                reservation.close();
            }
            return null;
        }).exceptionally(failure -> {
            net.methanium.veiled.Veiled.LOGGER.error("Could not release fork source pins for {}", target, failure);
            return null;
        });
    }
}
