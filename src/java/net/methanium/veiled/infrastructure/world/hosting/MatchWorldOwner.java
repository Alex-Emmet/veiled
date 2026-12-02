package net.methanium.veiled.infrastructure.world.hosting;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.infrastructure.world.preparation.RuntimeCreator;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.storage.IoProgress;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;

public final class MatchWorldOwner {
    private final MinecraftServer server;
    private final DynamicDimensionBackend backend;
    private final RuntimeLeaseRegistry leases;
    private final Map<String, ResolvedMatchSource> sources;
    private final RuntimeCreator creator;
    private final Consumer<ResolvedMatchSource> retireSource;
    private final Path staging;
    private final Map<MatchId, RuntimeCreation> creations = new HashMap<>();

    public MatchWorldOwner(MinecraftServer server, DynamicDimensionBackend backend, RuntimeLeaseRegistry leases,
            Map<String, ResolvedMatchSource> sources, RuntimeCreator creator, Consumer<ResolvedMatchSource> retireSource, Path staging) {
        this.server = server;
        this.staging = staging;
        this.sources = sources;
        this.retireSource = retireSource;
        this.leases = leases;
        this.backend = backend;
        this.creator = creator;
    }

    public RuntimeCreation open(MapDefinition map, MatchId matchId, Consumer<IoProgress> progress) {
        var id = requireAvailable(map, matchId);
        var source = new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), false,
            backend.hasMatchTemplate(map.worldTemplateId(), map.artifactRevision()));
        return retain(matchId, creator.openMatch(id, map, source, progress));
    }

    public RuntimeCreation open(ResolvedMatchSource source, MatchId matchId, Consumer<IoProgress> progress) {
        String id;
        MapDefinition map;
        try {
            map = source.definition();
            id = requireAvailable(map, matchId);
        } catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> retireSource.accept(source), failure);
            throw failure;
        }
        return retain(matchId, creator.openMatch(id, map, source, progress));
    }

    public RuntimeCreation open(PublishedMatchSource source, MatchId matchId, Consumer<IoProgress> progress) {
        var map = source.definition();
        var id = requireAvailable(map, matchId);
        return retain(matchId, creator.openMatch(id, map, source, staging, progress));
    }

    private RuntimeCreation retain(MatchId id, RuntimeCreation creation) {
        creations.put(id, creation);
        return creation;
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

    private String requireAvailable(MapDefinition map, MatchId matchId) {
        if (!server.isSameThread()) throw new IllegalStateException("Match world creation requires the server thread");
        Objects.requireNonNull(matchId, "matchId");
        if (map.kind() != MapKind.MATCH) throw new IllegalArgumentException("Match map required");

        String id = "match_" + matchId.value().toString().replace("-", "") + "_"
            + map.id().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        var previous = creations.get(matchId);
        if (previous != null && previous.settlementState() == Future.State.SUCCESS) creations.remove(matchId);
        if (creations.containsKey(matchId) || leases.contains(id)) {
            throw new IllegalStateException("Match runtime already exists");
        }
        return id;
    }

    public void cancel(MatchId id) {
        var creation = creations.get(id);
        if (creation != null) creation.cancel();
    }

    public boolean creationsSettled() {
        creations.values().removeIf(creation -> creation.settlementState() == Future.State.SUCCESS);
        return creations.isEmpty();
    }

    public void releaseSource(String id) {
        var source = sources.get(id);
        if (source == null) return;
        retireSource.accept(source);
        sources.remove(id, source);
    }
}
