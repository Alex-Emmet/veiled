package net.methanium.veiled.infrastructure.world.hosting;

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
        CompletableFuture<RuntimeMap> create(String id, MapDefinition definition, WorldSource source);
    }
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final RuntimeLeaseRegistry leases;
    private final Map<String, ResolvedMatchSource> sources;
    private record Creation(String id, IoCancellation cancellation) {}
    private final Map<MatchId, Creation> creations = new java.util.HashMap<>();
    private final Acquire acquire;

    public MatchWorldOwner(MinecraftServer server, DynamicDimensionBackend backend, RuntimeLeaseRegistry leases,
            Map<String, ResolvedMatchSource> sources, Acquire acquire) {
        this.server = server; this.backend = backend; this.leases = leases; this.sources = sources; this.acquire = acquire;
    }
    public CompletableFuture<RuntimeMap> create(MapDefinition definition, MatchId matchId) {
        return create(definition, matchId, null);
    }

    public CompletableFuture<RuntimeMap> create(PublishedMatchSource source, MatchId matchId, Path staging,
            WorldIoExecutor io) {
        var map = source.definition();
        var creation = reserve(map, matchId);
        var work = io.submitTimed(PerformanceStage.TEMPLATE_COPY,
            () -> source.materialize(staging, creation.cancellation()));
        return work.workerFinished().thenCompose(ignored -> work.completion()).thenComposeAsync(resolved -> {
            if (creation.cancellation().requested()) {
                resolved.close();
                return CompletableFuture.failedFuture(new CancellationException("Match creation cancelled"));
            }
            return acquire(creation.id(), resolved.definition(), resolved);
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
        Objects.requireNonNull(source);
        MapDefinition definition;
        try { definition = source.definition(); }
        catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(source, failure);
            throw failure;
        }
        return create(definition, matchId, source);
    }
    private CompletableFuture<RuntimeMap> create(MapDefinition map, MatchId matchId, ResolvedMatchSource source) {
        Creation creation;
        try {
            creation = reserve(map, matchId);
        } catch (RuntimeException | Error failure) {
            if (source != null) ResourceCleanup.closeAfterFailure(source, failure);
            throw failure;
        }
        try {
            return acquire(creation.id(), map, source)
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

    private Creation reserve(MapDefinition map, MatchId matchId) {
        Objects.requireNonNull(matchId, "matchId");
        if (map.kind() != MapKind.MATCH) throw new IllegalArgumentException("Match map required");
        String id = "match_" + matchId.value().toString().replace("-", "") + "_"
            + map.id().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        if (creations.containsKey(matchId) || leases.contains(id)) {
            throw new IllegalStateException("Match runtime already exists");
        }
        var creation = new Creation(id, new IoCancellation());
        creations.put(matchId, creation);
        return creation;
    }

    private CompletableFuture<RuntimeMap> acquire(String id, MapDefinition map, ResolvedMatchSource source) {
        if (source != null) sources.put(id, source);
        return acquire.create(id, map, new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), false,
            source == null ? backend.hasMatchTemplate(map.worldTemplateId(), map.artifactRevision()) : source.hasMatchTemplate(),
            source == null ? null : source.templates()));
    }

    private void settle(MatchId id, Creation creation, Throwable failure) {
        creations.remove(id, creation);
        if (failure != null) releaseSource(creation.id());
    }

    public void cancel(MatchId id) {
        var creation = creations.get(id);
        if (creation != null) {
            creation.cancellation().request();
            backend.cancelClone(creation.id());
        }
    }
    public void cancelAll() { for (var id : java.util.List.copyOf(creations.keySet())) cancel(id); }
    public boolean creationsSettled() { return creations.isEmpty(); }

    public void releaseSource(String id) {
        var source = sources.get(id);
        if (source == null) return;
        source.close();
        sources.remove(id, source);
    }
}
