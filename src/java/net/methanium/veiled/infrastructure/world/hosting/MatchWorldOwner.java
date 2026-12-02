package net.methanium.veiled.infrastructure.world.hosting;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;

/** Owns match creation and the source pin transferred with each runtime. */
public final class MatchWorldOwner {
    @FunctionalInterface public interface Acquire {
        CompletableFuture<RuntimeMap> create(String id, MapDefinition definition, WorldSource source, java.util.function.Consumer<IoProgress> progress);
    }
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final RuntimeLeaseRegistry leases;
    private final Map<String, ResolvedMatchSource> sources;
    private record Creation(String id, IoCancellation cancellation) {}
    private final Map<MatchId, Creation> creations = new java.util.HashMap<>();
    private final Acquire acquire;
    private final java.util.function.Consumer<ResolvedMatchSource> retireSource;
    private final java.util.function.Consumer<AutoCloseable> retireCleanup;

    public MatchWorldOwner(MinecraftServer server, DynamicDimensionBackend backend, RuntimeLeaseRegistry leases,
            Map<String, ResolvedMatchSource> sources, Acquire acquire, java.util.function.Consumer<ResolvedMatchSource> retireSource,
            java.util.function.Consumer<AutoCloseable> retireCleanup) {
        this.server = server; this.backend = backend; this.leases = leases; this.sources = sources; this.acquire = acquire;
        this.retireSource = retireSource;
        this.retireCleanup = retireCleanup;
    }
    public CompletableFuture<RuntimeMap> create(MapDefinition definition, MatchId matchId) {
        return create(definition, matchId, ignored -> {});
    }

    public CompletableFuture<RuntimeMap> create(MapDefinition definition, MatchId matchId,
            java.util.function.Consumer<IoProgress> progress) {
        return create(definition, matchId, null, progress);
    }

    public CompletableFuture<RuntimeMap> create(PublishedMatchSource source, MatchId matchId, Path staging,
            WorldIoExecutor io) {
        return create(source, matchId, staging, io, ignored -> {});
    }

    public CompletableFuture<RuntimeMap> create(PublishedMatchSource source, MatchId matchId, Path staging,
            WorldIoExecutor io, java.util.function.Consumer<IoProgress> progress) {
        var map = source.definition();
        var creation = reserve(map, matchId, progress);
        creation.cancellation().report("materialize", IoProgress.State.QUEUED);
        var work = io.submitTimed(PerformanceStage.TEMPLATE_COPY,
            () -> {
                creation.cancellation().report("materialize", IoProgress.State.RUNNING);
                source.requireCurrent();
                var resolved = source.materialize(staging, creation.cancellation(), retireCleanup);
                try {
                    source.requireCurrent();
                    return resolved;
                } catch (java.io.IOException | RuntimeException | Error failure) {
                    creation.cancellation().report("materialize", IoProgress.State.CLEANING);
                    retireSource.accept(resolved);
                    throw failure;
                }
            });
        return work.workerFinished().thenCompose(ignored -> work.completion()).thenComposeAsync(resolved -> {
            if (creation.cancellation().requested()) {
                retireSource.accept(resolved);
                return CompletableFuture.failedFuture(new CancellationException("Match creation cancelled"));
            }
            return acquire(creation.id(), resolved.definition(), resolved, progress);
        }, server).whenCompleteAsync((ignored, failure) -> settle(matchId, creation, failure), server);
    }

    public CompletableFuture<Void> verifyPublication(RuntimeMap runtime, PublishedMatchSource source, WorldIoExecutor io) {
        leases.require(runtime, WorldPurpose.MATCH);
        var materialized = sources.get(runtime.runtimeId());
        if (materialized == null || !source.publicationId().equals(materialized.publicationId())) {
            return CompletableFuture.failedFuture(new IllegalStateException("Runtime does not hold the selected match publication"));
        }
        var work = io.<Void>submitTimed(PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
            source.requireCurrent();
            return null;
        });
        return work.workerFinished().thenCompose(ignored -> work.completion());
    }
    // Consumes source on entry, including rejected creation.
    public CompletableFuture<RuntimeMap> create(ResolvedMatchSource source, MatchId matchId) {
        return create(source, matchId, ignored -> {});
    }

    public CompletableFuture<RuntimeMap> create(ResolvedMatchSource source, MatchId matchId,
            java.util.function.Consumer<IoProgress> progress) {
        Objects.requireNonNull(source);
        MapDefinition definition;
        try { definition = source.definition(); }
        catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> retireSource.accept(source), failure);
            throw failure;
        }
        return create(definition, matchId, source, progress);
    }
    private CompletableFuture<RuntimeMap> create(MapDefinition map, MatchId matchId, ResolvedMatchSource source,
            java.util.function.Consumer<IoProgress> progress) {
        Creation creation;
        try {
            creation = reserve(map, matchId, progress);
        } catch (RuntimeException | Error failure) {
            if (source != null) ResourceCleanup.closeAfterFailure(() -> retireSource.accept(source), failure);
            throw failure;
        }
        try {
            return acquire(creation.id(), map, source, progress)
                .whenCompleteAsync((ignored, failure) -> settle(matchId, creation, failure), server);
        } catch (RuntimeException | Error failure) {
            try {
                settle(matchId, creation, failure);
            } catch (RuntimeException cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private Creation reserve(MapDefinition map, MatchId matchId,
            java.util.function.Consumer<IoProgress> progress) {
        Objects.requireNonNull(matchId, "matchId");
        if (map.kind() != MapKind.MATCH) throw new IllegalArgumentException("Match map required");
        String id = "match_" + matchId.value().toString().replace("-", "") + "_"
            + map.id().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        if (creations.containsKey(matchId) || leases.contains(id)) {
            throw new IllegalStateException("Match runtime already exists");
        }
        var creation = new Creation(id, new IoCancellation(() -> false, progress));
        creations.put(matchId, creation);
        return creation;
    }

    private CompletableFuture<RuntimeMap> acquire(String id, MapDefinition map, ResolvedMatchSource source,
            java.util.function.Consumer<IoProgress> progress) {
        if (source != null) sources.put(id, source);
        return acquire.create(id, map, new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), false,
            source == null ? backend.hasMatchTemplate(map.worldTemplateId(), map.artifactRevision()) : source.hasMatchTemplate(),
            source == null ? null : source.templates()), progress);
    }

    private void settle(MatchId id, Creation creation, Throwable failure) {
        creations.remove(id, creation);
        if (failure != null) releaseSource(creation.id());
    }

    public void cancel(MatchId id) {
        var creation = creations.get(id);
        if (creation != null) {
            creation.cancellation().request();
            creation.cancellation().report("materialize", IoProgress.State.CANCELLING);
            backend.cancelClone(creation.id());
        }
    }
    public void cancelAll() { for (var id : java.util.List.copyOf(creations.keySet())) cancel(id); }
    public boolean creationsSettled() { return creations.isEmpty(); }

    public void releaseSource(String id) {
        var source = sources.get(id);
        if (source == null) return;
        retireSource.accept(source);
        sources.remove(id, source);
    }
}
