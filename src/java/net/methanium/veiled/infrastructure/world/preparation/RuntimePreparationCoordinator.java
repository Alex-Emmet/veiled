package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.runtime.RoomBorderCleanupJob;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.server.lobby.LobbyPreparationStage;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.minecraft.server.MinecraftServer;

final class RuntimePreparationCoordinator {
    private static final class State {
        OwnedSpatialPreparation spatial;
        ChunkPreparationHandle preparation;
        MatchChunkPreparation match;
        MatchChunkPreparation prefetch;
        ChunkPreparationHandle residency;
        RoomBorderCleanupJob cleanup;
        java.util.function.Consumer<MatchPreparationProgress> progress;
    }
    private final Map<String, State> states = new HashMap<>();
    private final MinecraftServer server;
    private final WorldPreparationService preparation;
    private final RuntimeArtifactResidency artifactResidency;
    private final BiFunction<RuntimeMap, WorldPurpose, WorldLease> leases;
    private final VeiledWorldConfig config;
    private final WorldIoExecutor geometryTasks;
    private final WorldIoExecutor artifactIo;
    private final Map<String, AcousticRuntime> spatialAcoustics = new HashMap<>();
    private final java.util.concurrent.ExecutorService acousticRuntimeWorkers;

    RuntimePreparationCoordinator(MinecraftServer server, WorldPreparationService preparation, RuntimeArtifactResidency artifacts,
            BiFunction<RuntimeMap, WorldPurpose, WorldLease> leases, VeiledWorldConfig config, WorldIoExecutor geometryTasks,
            WorldIoExecutor artifactIo, java.util.concurrent.ExecutorService acousticRuntimeWorkers) {
        this.server = server; this.preparation = preparation; this.artifactResidency = artifacts; this.leases = leases;
        this.config = config; this.geometryTasks = geometryTasks; this.acousticRuntimeWorkers = acousticRuntimeWorkers;
        this.artifactIo = artifactIo;
    }
    private WorldLease requireLease(RuntimeMap runtime, WorldPurpose purpose) { return leases.apply(runtime, purpose); }
    private State state(RuntimeMap runtime) { return states.computeIfAbsent(runtime.runtimeId(), ignored -> new State()); }
    private void prune(String id, State state) {
        if (state.spatial == null && state.preparation == null && state.match == null && state.prefetch == null && state.residency == null
                && state.cleanup == null && state.progress == null) states.remove(id, state);
    }
    CompletableFuture<PreparedSpatialRuntime> prepareSpatialWorld(RuntimeMap runtime, LobbyRelease release,
            SpatialContextId contextId, VoiceContributionSink sink) {
        return prepareSpatialWorld(runtime, release, null, contextId, sink).result();
    }

    OwnedSpatialPreparation prepareSpatialWorld(RuntimeMap runtime, LobbyRelease release, InstalledLobby installed,
            SpatialContextId contextId, VoiceContributionSink sink) {
        var purpose = runtime.purpose();
        requireLease(runtime, purpose);
        if (!runtime.definition().equals(release.definition())) throw new IllegalArgumentException("Lobby release definition mismatch");
        var owned = state(runtime);
        if (owned.spatial != null || owned.preparation != null || owned.residency != null
                || spatialAcoustics.containsKey(runtime.runtimeId()))
            throw new IllegalStateException("Spatial preparation already owned");
        var attempt = new OwnedSpatialPreparation(() -> {
            if (states.get(runtime.runtimeId()) != owned) return;
            cancelPreparationTickets(runtime);
            releaseLobbyResidency(runtime);
        });
        owned.spatial = attempt;
        try {
            var read = artifactResidency.lobbyRead(release, installed);
            var work = artifactIo.submitCancellable(() -> net.methanium.veiled.debug.performance.PerformanceTimer.measure(
                PerformanceStage.ACOUSTIC_ARTIFACT_READ, read), () -> {}, RuntimeArtifactResidency.LoadedArtifacts::close);
            attempt.trackWorker(work);
            work.workerFinished().thenCompose(ignored -> work.completion()).thenComposeAsync(data -> {
                RuntimeArtifactResidency.LoadedArtifacts loaded;
                try {
                    requireLease(runtime, purpose);
                    attempt.advance(LobbyPreparationStage.LOADING_CHUNKS);
                    loaded = artifactResidency.retainLobby(runtime, data, installed);
                } catch (RuntimeException | Error failure) {
                    data.close();
                    throw failure;
                }
                var handle = preparation.prepareAcousticAreaAsync(runtime.level(), runtime.definition());
                var chunks = registerPreparation(runtime, purpose, handle);
                return chunks.thenComposeAsync(ignored -> {
                    requirePreparation(runtime, purpose, owned, handle);
                    var report = new net.methanium.veiled.map.validation.MapWorldValidator().validate(runtime.definition(), runtime.level());
                    if (!report.valid()) throw new net.methanium.veiled.map.validation.MapCompilationException(report.issues());
                    net.methanium.veiled.map.validation.MapWorldValidator.requireSafeStanding(runtime.level(), runtime.definition().daySpawn());
                    var residentChunks = new java.util.HashSet<Long>();
                    var spawn = runtime.definition().daySpawn();
                    residentChunks.add(net.minecraft.world.level.ChunkPos.pack(net.minecraft.util.Mth.floor(spawn.x()) >> 4,
                        net.minecraft.util.Mth.floor(spawn.z()) >> 4));
                    for (var portal : loaded.topology().portals()) {
                        residentChunks.add(net.minecraft.world.level.ChunkPos.pack(portal.position().getX() >> 4,
                            portal.position().getZ() >> 4));
                    }
                    var residency = preparation.prepareRequiredChunks(runtime.level(), residentChunks);
                    owned.residency = residency;
                    return residency.future().thenApplyAsync(ready -> {
                        requirePreparation(runtime, purpose, owned, handle);
                        attempt.advance(LobbyPreparationStage.ATTACHING_SCENE);
                        var acoustic = new AcousticRuntime(runtime.level(), loaded.topology(), config.acousticSearchMode(),
                            acousticRuntimeWorkers, contextId, sink);
                        spatialAcoustics.put(runtime.runtimeId(), acoustic);
                        return new PreparedSpatialRuntime(runtime, acoustic, loaded.navigation(), runtime.definition().spatial());
                    }, server);
                }, server);
            }, server).whenCompleteAsync((prepared, failure) -> {
                if (failure != null && states.get(runtime.runtimeId()) == owned)
                    artifactResidency.releaseRuntime(runtime.runtimeId());
                attempt.complete(prepared, failure);
            }, server);
        } catch (RuntimeException failure) {
            attempt.complete(null, failure);
        }
        return attempt;
    }

    void releaseSpatialAcoustics(String runtimeId) {
        var acoustic = spatialAcoustics.get(runtimeId);
        if (acoustic == null) return;
        acoustic.release();
        spatialAcoustics.remove(runtimeId, acoustic);
    }

    void retireSpatialPreparation(RuntimeMap runtime, boolean awaitSettlement) {
        var owned = states.get(runtime.runtimeId());
        if (owned == null || owned.spatial == null) return;
        var attempt = owned.spatial;
        if (awaitSettlement && (!attempt.workersFinished().isDone() || !attempt.settled().isDone()))
            throw new IllegalStateException("Primary lobby preparation is still settling");
        owned.spatial = null;
        prune(runtime.runtimeId(), owned);
    }

    CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime,
            java.util.function.Consumer<MatchPreparationProgress> progress) {
        requireLease(runtime, WorldPurpose.MATCH);
        progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_CHUNKS));
        var owned = state(runtime);
        var chunks = preparation.prepareMatchStaged(runtime.level(), runtime.definition());
        if (owned.match != null) {
            chunks.cancel();
            throw new IllegalStateException("Runtime already has match preparation");
        }
        owned.match = chunks;
        owned.progress = progress;
        return chunks.readiness().initialReady().thenComposeAsync(ignored -> {
                requireMatchPreparation(runtime, owned, chunks);
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_ACOUSTICS));
                return artifactResidency.load(runtime, chunks);
            }, server).thenComposeAsync(loaded -> {
                requireMatchPreparation(runtime, owned, chunks);
                var definition = runtime.definition();
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                var topology = loaded.topology();
                var planning = geometryTasks.submit(() -> net.methanium.veiled.debug.performance.PerformanceTimer.measure(
                    net.methanium.veiled.debug.performance.PerformanceStage.POSITION_PLAN_BUILD,
                    () -> new net.methanium.veiled.position.RuntimePositionPlanBuilder().build(definition, topology)));
                return planning.workerFinished().thenCompose(nothing -> planning.completion());
            }, server).thenComposeAsync(positions -> {
                requireMatchPreparation(runtime, owned, chunks);
                var loaded = artifactResidency.retainRuntime(runtime, chunks);
                var topology = loaded.topology();
                if (topology.requiresMatchTemplate() && !loaded.matchTemplate())
                    throw new IllegalStateException("Published revision is missing its match template");
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                var ownedRooms = new java.util.HashSet<>(positions.houseRooms().values());
                var portalRooms = new net.methanium.veiled.infrastructure.acoustic.access.PortalRoomIndex(topology);
                var requiredEntrances = new java.util.HashSet<Long>();
                for (var portal : topology.portals()) if (portalRooms.rooms(portal.position()).stream().anyMatch(ownedRooms::contains))
                    requiredEntrances.add(net.minecraft.world.level.ChunkPos.pack(portal.position().getX() >> 4, portal.position().getZ() >> 4));
                var entrancesHandle = preparation.prepareRequiredChunks(runtime.level(), requiredEntrances);
                chunks.require(entrancesHandle);
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.REMOVING_ROOM_BORDERS));
                var cleanup = new RoomBorderCleanupJob(runtime.level(),
                    loaded.matchTemplate()
                        ? java.util.List.of() : topology.roomBorderPositions());
                owned.cleanup = cleanup;
                var entrancesReady = entrancesHandle.future().thenApply(ignored -> (Void) null);
                return CompletableFuture.allOf(cleanup.future(), entrancesReady).thenApplyAsync(ignored -> {
                    requireMatchPreparation(runtime, owned, chunks);
                    progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_PORTALS));
                    new MatchPortalGeometryValidator().validate(runtime.level(), topology, Set.copyOf(ownedRooms));
                    requireMatchPreparation(runtime, owned, chunks);
                    progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.PREPARING_SESSION));
                    return new PreparedMatchRuntime(runtime,
                        new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime(runtime.level(), topology, config.acousticSearchMode(), acousticRuntimeWorkers), positions,
                        config.navigationGraphSharing() ? loaded.navigation() : null,
                        chunks.readiness().phaseReady());
                }, server);
            }, server).whenCompleteAsync((ignored, failure) -> {
                artifactResidency.releasePreparation(chunks);
                if (states.get(runtime.runtimeId()) == owned && owned.match == chunks) {
                    owned.progress = null;
                    if (failure != null) artifactResidency.releaseRuntime(runtime.runtimeId());
                }
                prune(runtime.runtimeId(), owned);
            }, server);
    }

    private void requireMatchPreparation(RuntimeMap runtime, State owned, MatchChunkPreparation handle) {
        requireLease(runtime, WorldPurpose.MATCH);
        if (owned == null || handle == null || states.get(runtime.runtimeId()) != owned || owned.match != handle)
            throw new java.util.concurrent.CancellationException("Match preparation was released");
        if (handle.readiness().phaseReady().isCompletedExceptionally()) handle.readiness().phaseReady().join();
    }

    CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime) {
        requireLease(runtime, WorldPurpose.EDIT);
        return registerPreparation(runtime, WorldPurpose.EDIT,
            preparation.prepareNewEditorAsync(runtime.level(), runtime.definition().daySpawn()));
    }

    CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime) {
        requireLease(runtime, WorldPurpose.PREVIEW);
        return registerPreparation(runtime, WorldPurpose.PREVIEW,
            preparation.preparePreviewAsync(runtime.level(), runtime.definition()));
    }

    CompletableFuture<Void> registerPreparation(RuntimeMap runtime, WorldPurpose expected, ChunkPreparationHandle handle) {
        var owned = state(runtime);
        if (owned.preparation != null) {
            handle.cancel();
            throw new IllegalStateException("Runtime already has preparation work: " + runtime.runtimeId());
        }
        owned.preparation = handle;
        return handle.future().thenAcceptAsync(prepared -> {
            requirePreparation(runtime, expected, owned, handle);
        }, server);
    }
    void releasePreparation(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        if (owned == null) return;
        if (owned.match != null) {
            var pending = owned.match;
            owned.match = null;
            pending.cancel();
            artifactResidency.releasePreparation(pending);
            artifactResidency.releaseRuntime(runtime.runtimeId());
        }
        if (owned.prefetch != null) { owned.prefetch.cancel(); owned.prefetch = null; }
        if (owned.preparation != null) { owned.preparation.cancel(); owned.preparation = null; }
        prune(runtime.runtimeId(), owned);
    }
    void activatePreparedRuntime(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        var chunks = owned == null ? null : owned.match;
        requireMatchPreparation(runtime, owned, chunks);
        chunks.readiness().phaseReady().join();
        chunks.transferToRuntime();
        owned.match = null;
        owned.prefetch = chunks;
        chunks.readiness().allReady().whenCompleteAsync((ignored, failure) -> {
            if (states.get(runtime.runtimeId()) != owned || owned.prefetch != chunks) return;
            if (failure != null) {
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.CHUNK_BACKGROUND_FAILURES, 1);
                net.methanium.veiled.Veiled.LOGGER.warn("Background chunk preparation failed for {}", runtime.runtimeId(), failure);
            }
            chunks.release();
            owned.prefetch = null;
            prune(runtime.runtimeId(), owned);
        }, server);
    }
    void cancelPreparation(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        if (owned != null && owned.spatial != null) owned.spatial.cancel();
        else cancelPreparationTickets(runtime);
    }

    private void cancelPreparationTickets(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        if (owned == null) return;
        if (owned.cleanup != null) { owned.cleanup.cancel(); owned.cleanup = null; }
        owned.progress = null;
        releasePreparation(runtime);
    }
    void releaseLobbyResidency(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        if (owned != null && owned.residency != null) { owned.residency.cancel(); owned.residency = null; prune(runtime.runtimeId(), owned); }
    }
    CompletableFuture<Void> prepareTemplate(RuntimeMap runtime, net.methanium.veiled.map.model.MapDefinition definition,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology, java.util.function.Supplier<CompletableFuture<Void>> publish) {
        var handle = preparation.prepareMatch(runtime.level(), definition);
        var ready = registerPreparation(runtime, WorldPurpose.PREVIEW, handle);
        var owned = state(runtime);
        return ready.thenComposeAsync(ignored -> {
            requirePreparation(runtime, WorldPurpose.PREVIEW, owned, handle);
            var cleanup = new RoomBorderCleanupJob(runtime.level(), topology);
            owned.cleanup = cleanup;
            return cleanup.future();
        }, server).thenComposeAsync(ignored -> {
            requirePreparation(runtime, WorldPurpose.PREVIEW, owned, handle);
            return publish.get();
        }, server);
    }

    private void requirePreparation(RuntimeMap runtime, WorldPurpose purpose, State owned, ChunkPreparationHandle handle) {
        requireLease(runtime, purpose);
        if (states.get(runtime.runtimeId()) != owned || owned.preparation != handle)
            throw new java.util.concurrent.CancellationException("Preparation was released");
    }
    int count() { return states.values().stream().mapToInt(s -> (s.preparation == null ? 0 : 1) + (s.match == null ? 0 : 1) + (s.prefetch == null ? 0 : 1)).sum(); }
    void shutdown() {
        for (var owned : java.util.List.copyOf(states.values())) {
            if (owned.spatial != null) owned.spatial.cancel();
            if (owned.preparation != null) owned.preparation.cancel();
            if (owned.match != null) owned.match.cancel();
            if (owned.prefetch != null) owned.prefetch.cancel();
            if (owned.residency != null) owned.residency.cancel();
            if (owned.cleanup != null) owned.cleanup.cancel();
        }
        states.clear();
    }
    void tick() {
        for (var entry : java.util.List.copyOf(states.entrySet())) {
            var owned = entry.getValue();
            var cleanup = owned.cleanup;
            if (cleanup != null) {
                cleanup.step(config.preparationLimits().borderBlocksPerTick(), config.preparationLimits().borderNanosPerTick());
                if (owned.progress != null) owned.progress.accept(new MatchPreparationProgress(MatchPreparationStage.REMOVING_ROOM_BORDERS, cleanup.processed(), cleanup.total(), "removed=" + cleanup.removed()));
                if (cleanup.future().isDone() && owned.cleanup == cleanup) owned.cleanup = null;
            }
            if (owned.progress != null) {
                var match = owned.match;
                if (match != null && !match.readiness().initialReady().isDone()) owned.progress.accept(new MatchPreparationProgress(MatchPreparationStage.LOADING_CHUNKS, match.completedChunks(), match.requiredChunks(), "initial"));
                var chunks = owned.preparation;
                if (chunks != null && !chunks.future().isDone()) owned.progress.accept(new MatchPreparationProgress(MatchPreparationStage.LOADING_CHUNKS, chunks.completedChunks(), chunks.requiredChunks(), ""));
            }
            prune(entry.getKey(), owned);
        }
    }
}
