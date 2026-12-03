package net.methanium.veiled.infrastructure.world.preparation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;

import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticPageKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.runtime.RoomBorderCleanupJob;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.OwnerResultMailbox;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.position.RuntimePositionPlanBuilder;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.runtime.ServerThreadExecutor;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;

final class RuntimePreparationCoordinator {
    private static final class State {
        LobbyPreparationJob spatial;
        ChunkPreparationHandle preparation;
        MatchChunkPreparation match;
        MatchChunkPreparation prefetch;
        ChunkPreparationHandle phasePortals;
        RoomBorderCleanupJob cleanup;
        TemplateBorderCursor templateBorders;
        MatchPortalGeometryValidator.Job portalValidation;
        java.util.function.Consumer<MatchPreparationProgress> progress;
        Runnable acousticPreparation;
        CompletableFuture<PreparedMatchRuntime> acousticReady;
        CompletableFuture<Void> retiredChunks;

        void retainRetirement(CompletableFuture<Void> receipt) {
            retiredChunks = retiredChunks == null ? receipt : CompletableFuture.allOf(retiredChunks, receipt);
        }

        boolean chunksRetired() {
            if (retiredChunks == null) return true;
            if (!retiredChunks.isDone()) return false;
            retiredChunks.join();
            return true;
        }
    }
    private static final class TemplateBorderCursor {
        private static final int PAGES_PER_READ = 16;
        private final AcousticTopology topology;
        private final IoCancellation cancellation = new IoCancellation();
        private long offset;

        TemplateBorderCursor(AcousticTopology topology) {
            this.topology = topology;
        }

        record Batch(List<BlockPos> positions, boolean complete) {}

        void cancel() { cancellation.request(); }
        void check() { cancellation.check(); }

        Batch read() throws IOException {
            var positions = new ArrayList<BlockPos>();
            if (!topology.paged()) {
                var borders = topology.roomBorderPositions();
                cancellation.check();
                if (offset == borders.size()) return new Batch(positions, true);
                long column = ChunkPos.pack(borders.get((int) offset));
                while (offset < borders.size() && positions.size() < AcousticPageKey.CELL_COUNT) {
                    var position = borders.get((int) offset);
                    if (ChunkPos.pack(position) != column) break;
                    positions.add(position);
                    offset++;
                }
                return new Batch(positions, offset == borders.size());
            }

            long pages = topology.pageCount();
            for (int examined = 0; offset < pages && examined < PAGES_PER_READ && positions.isEmpty(); examined++) {
                cancellation.check();
                var page = topology.page(offset++);
                for (int cell = 0; cell < AcousticPageKey.CELL_COUNT; cell++) {
                    if (page.typeAt(cell) == AcousticCellType.ROOM_BORDER) positions.add(page.key().position(cell));
                }
            }
            return new Batch(positions, offset == pages);
        }
    }

    private record MatchGeometry(RuntimePositionPlan positions, MatchPortalGeometryValidator.Plan portals,
            java.util.List<net.minecraft.core.BlockPos> borders, Set<Long> borderChunks, CompiledBoundaryVolume boundary) {}

    private final java.util.SequencedMap<String, State> states = new java.util.LinkedHashMap<>();
    private final java.util.concurrent.Executor serverTasks;
    private final WorldPreparationService preparation;
    private final RuntimeArtifactResidency artifactResidency;
    private final BiFunction<RuntimeMap, WorldPurpose, WorldLease> leases;
    private final VeiledWorldConfig config;
    private final WorldIoExecutor geometryTasks;
    private final WorldIoExecutor artifactIo;
    record SpatialRuntime(AcousticRuntime acoustic, LobbyChunkPreparation.Active chunks) {
        void release() {
            try {
                acoustic.release();
            } catch (RuntimeException failure) {
                net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(chunks, failure);
                throw failure;
            }
            chunks.close();
        }
    }
    private final Map<String, SpatialRuntime> spatialRuntimes = new HashMap<>();
    private final java.util.concurrent.ExecutorService acousticRuntimeWorkers;
    private long drainSlice;

    RuntimePreparationCoordinator(MinecraftServer server, WorldPreparationService preparation, RuntimeArtifactResidency artifacts,
            BiFunction<RuntimeMap, WorldPurpose, WorldLease> leases, VeiledWorldConfig config, WorldIoExecutor geometryTasks,
            WorldIoExecutor artifactIo, java.util.concurrent.ExecutorService acousticRuntimeWorkers) {
        this.serverTasks = ServerThreadExecutor.duringShutdown(server);
        this.preparation = preparation; this.artifactResidency = artifacts; this.leases = leases;
        this.config = config; this.geometryTasks = geometryTasks; this.acousticRuntimeWorkers = acousticRuntimeWorkers;
        this.artifactIo = artifactIo;
        preparation.configure(config.preparationLimits(), geometryTasks);
    }
    private WorldLease requireLease(RuntimeMap runtime, WorldPurpose purpose) { return leases.apply(runtime, purpose); }
    private State state(RuntimeMap runtime) { return states.computeIfAbsent(runtime.runtimeId(), ignored -> new State()); }
    private void prune(String id, State state) {
        if (state.spatial == null && state.preparation == null && state.match == null && state.prefetch == null && state.phasePortals == null
                && state.cleanup == null && state.templateBorders == null
                && state.portalValidation == null && state.progress == null && state.acousticPreparation == null
                && (state.retiredChunks == null || state.retiredChunks.state() == java.util.concurrent.Future.State.SUCCESS))
            states.remove(id, state);
    }
    CompletableFuture<PreparedSpatialRuntime> prepareSpatialWorld(RuntimeMap runtime, LobbyRelease release,
            SpatialContextId contextId, VoiceContributionSink sink) {
        return prepareSpatialWorld(runtime, release, null, contextId, sink, System::nanoTime).result();
    }

    OwnedSpatialPreparation prepareSpatialWorld(RuntimeMap runtime, LobbyRelease release, InstalledLobby installed,
            SpatialContextId contextId, VoiceContributionSink sink, LongSupplier clock) {
        var purpose = runtime.purpose();
        requireLease(runtime, purpose);
        if (!runtime.definition().equals(release.definition())) throw new IllegalArgumentException("Lobby release definition mismatch");
        var owned = state(runtime);
        if (owned.spatial != null || owned.preparation != null || spatialRuntimes.containsKey(runtime.runtimeId()))
            throw new IllegalStateException("Spatial preparation already owned");

        var cancellation = new IoCancellation();
        var cleanup = new LobbyPreparationJob.ArtifactCleanup(resource ->
            net.methanium.veiled.server.lifecycle.DetachedStorageDrain.releaseAfterRetrying(
                "Unclaimed lobby artifact", CompletableFuture.completedFuture(null), resource).settled());
        var read = artifactResidency.lobbyRead(runtime, release, installed, cancellation, cleanup::retire);
        var work = artifactIo.submitCancellableTimed(PerformanceStage.ACOUSTIC_ARTIFACT_READ,
            read, cancellation::request, cleanup::retire);
        var mailbox = new OwnerResultMailbox<>(work, cleanup::retire);
        owned.spatial = new LobbyPreparationJob(runtime, installed, contextId, sink, cancellation, mailbox, cleanup, clock);
        return owned.spatial.handle();
    }

    void releaseSpatialAcoustics(String runtimeId) {
        var runtime = spatialRuntimes.get(runtimeId);
        if (runtime == null) return;
        states.computeIfAbsent(runtimeId, ignored -> new State()).retainRetirement(runtime.chunks().settlement());
        runtime.release();
        spatialRuntimes.remove(runtimeId, runtime);
    }

    void retireSpatialPreparation(RuntimeMap runtime, boolean awaitSettlement) {
        var owned = states.get(runtime.runtimeId());
        if (owned == null || owned.spatial == null) return;
        var attempt = owned.spatial.handle();
        if (awaitSettlement && (!attempt.workersFinished().isDone() || !attempt.settled().isDone()
                || !attempt.artifactCleanup().isDone()))
            throw new IllegalStateException("Primary lobby preparation is still settling");
        if (awaitSettlement) attempt.artifactCleanup().join();
        owned.retainRetirement(CompletableFuture.allOf(attempt.workersFinished(), attempt.settled(),
            attempt.artifactCleanup(), owned.spatial.chunkSettlement()));
        owned.spatial = null;
        prune(runtime.runtimeId(), owned);
    }

    record DetachedPrimaryPreparation(CompletableFuture<Void> cleanup,
            java.util.function.Supplier<CompletableFuture<Void>> otherWorkers) {}

    DetachedPrimaryPreparation detachPrimaryLobbyPreparation(RuntimeMap runtime) {
        var id = runtime.runtimeId();
        var owned = states.get(id);
        if (owned == null) return new DetachedPrimaryPreparation(CompletableFuture.completedFuture(null), null);

        var spatial = owned.spatial;
        if (spatial != null) {
            var attempt = spatial.handle();
            attempt.cancel();
            owned.retainRetirement(CompletableFuture.allOf(attempt.workersFinished(), attempt.settled(),
                attempt.artifactCleanup(), spatial.chunkSettlement()));
        }

        var cleanup = owned.retiredChunks == null ? CompletableFuture.<Void>completedFuture(null) : owned.retiredChunks;
        var detached = new DetachedPrimaryPreparation(cleanup, spatial == null ? null : spatial.otherArtifactWorkers(artifactIo));
        states.remove(id, owned);
        return detached;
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
            }, serverTasks).thenComposeAsync(loaded -> {
                requireMatchPreparation(runtime, owned, chunks);
                var definition = runtime.definition();
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                var topology = loaded.topology();
                var artifact = artifactResidency.retainPreparation(chunks);
                var planning = geometryTasks.submit(() -> {
                    var positions = PerformanceTimer.measure(PerformanceStage.POSITION_PLAN_BUILD,
                        () -> new RuntimePositionPlanBuilder().build(definition, topology));
                    var houseRooms = Set.copyOf(positions.houseRooms().values());
                    var contract = definition.boundaryContract();
                    var boundary = definition.playArea() != null && contract.equals(BoundaryGeometryContract.V2)
                        ? BoundaryCompiler.forContract(contract).compile(PlayerMovementPlan.mapVolume(definition)) : null;
                    var borders = loaded.matchTemplate() ? java.util.List.<net.minecraft.core.BlockPos>of()
                        : topology.roomBorderPositions();
                    var borderChunks = borders.stream().map(pos ->
                        net.minecraft.world.level.ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
                    return new MatchGeometry(positions, MatchPortalGeometryValidator.plan(topology, houseRooms),
                        borders, borderChunks, boundary);
                });
                return planning.workerFinished().whenComplete((nothing, failure) -> artifact.close())
                    .thenCompose(nothing -> planning.completion());
            }, serverTasks).thenComposeAsync(geometry -> {
                requireMatchPreparation(runtime, owned, chunks);
                var loaded = artifactResidency.retainRuntime(runtime, chunks);
                var topology = loaded.topology();
                if (topology.requiresMatchTemplate() && !loaded.matchTemplate())
                    throw new IllegalStateException("Published revision is missing its match template");
                progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                var entrancesHandle = preparation.prepareRequiredChunks(runtime.level(), geometry.portals().entranceChunks());
                chunks.require(entrancesHandle);
                var entrancesReady = entrancesHandle.future().thenApply(ignored -> (Void) null);
                var bordersReady = removeRoomBorders(runtime, owned, chunks, geometry, progress);
                return CompletableFuture.allOf(bordersReady, entrancesReady).thenComposeAsync(ignored -> {
                    requireMatchPreparation(runtime, owned, chunks);
                    progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_PORTALS));
                    var validation = new MatchPortalGeometryValidator.Job(runtime.level(), geometry.portals(),
                        () -> requireMatchPreparation(runtime, owned, chunks));
                    owned.portalValidation = validation;
                    return validation.future();
                }, serverTasks).thenComposeAsync(ignored -> {
                    requireMatchPreparation(runtime, owned, chunks);
                    progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.PREPARING_SESSION));
                    var acoustic = new AcousticRuntime(runtime.level(), topology, config.acousticSearchMode(), acousticRuntimeWorkers);
                    if (topology.paged()) acoustic.retainArtifact(loaded.retain().get());
                    var required = chunks.requiredMembership();
                    var ready = new CompletableFuture<PreparedMatchRuntime>();
                    owned.acousticReady = ready;
                    owned.acousticPreparation = () -> {
                        try {
                            requireMatchPreparation(runtime, owned, chunks);
                            if (!acoustic.prepareMembership(required)) return;
                            owned.acousticPreparation = null;
                            owned.acousticReady = null;
                            ready.complete(new PreparedMatchRuntime(runtime, acoustic,
                                geometry.positions(), config.navigationGraphSharing() ? loaded.navigation() : null,
                                chunks.readiness().phaseReady(), geometry.boundary(), geometry.portals()));
                        } catch (RuntimeException failure) {
                            owned.acousticPreparation = null;
                            owned.acousticReady = null;
                            net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(acoustic::release, failure);
                            ready.completeExceptionally(failure);
                        }
                    };
                    ready.whenComplete((prepared, failure) -> {
                        if (failure != null) acoustic.release();
                    });
                    return ready;
                }, serverTasks);
            }, serverTasks).whenCompleteAsync((ignored, failure) -> {
                artifactResidency.releasePreparation(chunks);
                if (states.get(runtime.runtimeId()) == owned && owned.match == chunks) {
                    owned.progress = null;
                    if (failure != null) artifactResidency.releaseRuntime(runtime.runtimeId());
                }
                prune(runtime.runtimeId(), owned);
            }, serverTasks);
    }

    private CompletableFuture<Void> removeRoomBorders(RuntimeMap runtime, State owned, MatchChunkPreparation chunks,
            MatchGeometry geometry, java.util.function.Consumer<MatchPreparationProgress> progress) {
        if (geometry.borders().isEmpty()) return CompletableFuture.completedFuture(null);

        var borderChunks = preparation.prepareRequiredChunks(runtime.level(), geometry.borderChunks());
        owned.preparation = borderChunks;
        return borderChunks.future().thenComposeAsync(lease -> {
            requireMatchPreparation(runtime, owned, chunks);
            progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.REMOVING_ROOM_BORDERS));
            owned.cleanup = new RoomBorderCleanupJob(runtime.level(), geometry.borders());
            return owned.cleanup.future();
        }, serverTasks).whenCompleteAsync((ignored, failure) -> {
            if (owned.preparation != borderChunks) return;
            owned.retainRetirement(borderChunks.settlement());
            borderChunks.cancel();
            owned.preparation = null;
        }, serverTasks);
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
        }, serverTasks);
    }
    void releasePreparation(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        if (owned == null) return;
        if (owned.templateBorders != null) owned.templateBorders.cancel();
        if (owned.cleanup != null) {
            owned.cleanup.cancel();
            owned.cleanup = null;
        }
        if (owned.acousticReady != null) {
            var ready = owned.acousticReady;
            owned.acousticReady = null;
            owned.acousticPreparation = null;
            ready.cancel(false);
        }
        if (owned.portalValidation != null) {
            owned.portalValidation.cancel();
            owned.portalValidation = null;
        }
        if (owned.match != null) {
            var pending = owned.match;
            owned.match = null;
            owned.retainRetirement(pending.settlement());
            pending.cancel();
            artifactResidency.releasePreparation(pending);
            artifactResidency.releaseRuntime(runtime.runtimeId());
        }
        if (owned.prefetch != null) {
            owned.retainRetirement(owned.prefetch.settlement());
            owned.prefetch.cancel();
            owned.prefetch = null;
        }
        if (owned.phasePortals != null) releasePortalChunks(runtime, owned.phasePortals);
        if (owned.preparation != null) {
            owned.retainRetirement(owned.preparation.settlement());
            owned.preparation.cancel();
            owned.preparation = null;
        }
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
            owned.retainRetirement(chunks.settlement());
            chunks.release();
            owned.prefetch = null;
            prune(runtime.runtimeId(), owned);
        }, serverTasks);
    }
    ChunkPreparationHandle preparePortalChunks(RuntimeMap runtime, Set<Long> chunks) {
        requireLease(runtime, WorldPurpose.MATCH);
        var owned = state(runtime);
        if (owned.phasePortals != null) throw new IllegalStateException("Portal chunks are already owned by " + runtime.runtimeId());
        var handle = preparation.prepareRequiredChunks(runtime.level(), chunks);
        owned.phasePortals = handle;
        return handle;
    }

    void releasePortalChunks(RuntimeMap runtime, ChunkPreparationHandle handle) {
        var owned = states.get(runtime.runtimeId());
        if (owned == null || owned.phasePortals != handle) return;
        owned.retainRetirement(handle.settlement());
        owned.phasePortals = null;
        handle.cancel();
        prune(runtime.runtimeId(), owned);
    }

    void cancelPreparation(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        if (owned != null && owned.spatial != null) owned.spatial.handle().cancel();
        else cancelPreparationTickets(runtime);
    }

    private void cancelPreparationTickets(RuntimeMap runtime) {
        var owned = states.get(runtime.runtimeId());
        if (owned == null) return;
        owned.progress = null;
        releasePreparation(runtime);
    }
    CompletableFuture<Void> prepareTemplate(RuntimeMap runtime,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology, java.util.function.Supplier<CompletableFuture<Void>> publish) {
        requireLease(runtime, WorldPurpose.PREVIEW);
        var owned = state(runtime);
        if (owned.templateBorders != null || owned.preparation != null)
            throw new IllegalStateException("Runtime already has preparation work: " + runtime.runtimeId());
        var borders = new TemplateBorderCursor(topology);
        owned.templateBorders = borders;
        var cleaned = new CompletableFuture<Void>();
        prepareTemplateBorders(runtime, owned, borders, cleaned);
        return cleaned.thenComposeAsync(ignored -> {
            borders.check();
            requireLease(runtime, WorldPurpose.PREVIEW);
            return publish.get();
        }, serverTasks).whenCompleteAsync((ignored, failure) -> {
            owned.templateBorders = null;
            prune(runtime.runtimeId(), owned);
        }, serverTasks).copy();
    }

    private void prepareTemplateBorders(RuntimeMap runtime, State owned, TemplateBorderCursor borders,
            CompletableFuture<Void> completion) {
        try {
            borders.check();
            var planning = geometryTasks.submit(borders::read);
            var resolved = planning.workerFinished().thenCompose(ignored -> planning.completion());
            resolved.thenComposeAsync(batch -> {
                borders.check();
                requireLease(runtime, WorldPurpose.PREVIEW);
                return batch.positions().isEmpty() ? CompletableFuture.completedFuture(batch.complete())
                    : cleanTemplateBorderColumn(runtime, owned, borders, batch).thenApply(ignored -> batch.complete());
            }, serverTasks).whenCompleteAsync((complete, failure) -> {
                if (failure != null) completion.completeExceptionally(failure);
                else if (complete) completion.complete(null);
                else prepareTemplateBorders(runtime, owned, borders, completion);
            }, serverTasks);
        } catch (RuntimeException | Error failure) {
            completion.completeExceptionally(failure);
        }
    }

    private CompletableFuture<Void> cleanTemplateBorderColumn(RuntimeMap runtime, State owned,
            TemplateBorderCursor borders, TemplateBorderCursor.Batch batch) {
        var center = ChunkPos.containing(batch.positions().getFirst());
        var neighbors = new java.util.HashSet<Long>();
        ChunkPos.rangeClosed(center, 1).forEach(chunk -> neighbors.add(chunk.pack()));
        var handle = preparation.prepareRequiredChunks(runtime.level(), neighbors);
        var retired = preparation.awaitStorageRetirement(runtime.level(), handle, neighbors);
        var cleaned = registerPreparation(runtime, WorldPurpose.PREVIEW, handle).thenComposeAsync(ignored -> {
            borders.check();
            requirePreparation(runtime, WorldPurpose.PREVIEW, owned, handle);
            var cleanup = new RoomBorderCleanupJob(runtime.level(), batch.positions());
            owned.cleanup = cleanup;
            return cleanup.future();
        }, serverTasks);
        return cleaned.handleAsync((ignored, failure) -> {
            if (owned.preparation == handle) owned.preparation = null;
            handle.cancel();
            return retired.thenCompose(settled -> failure == null
                ? CompletableFuture.<Void>completedFuture(null) : CompletableFuture.<Void>failedFuture(failure));
        }, serverTasks).thenCompose(receipt -> receipt);
    }

    private void requirePreparation(RuntimeMap runtime, WorldPurpose purpose, State owned, ChunkPreparationHandle handle) {
        requireLease(runtime, purpose);
        if (states.get(runtime.runtimeId()) != owned || owned.preparation != handle)
            throw new java.util.concurrent.CancellationException("Preparation was released");
    }
    int count() { return states.values().stream().mapToInt(s -> (s.preparation == null ? 0 : 1) + (s.match == null ? 0 : 1) + (s.prefetch == null ? 0 : 1)).sum(); }
    void beginShutdown() {
        spatialRuntimes.values().forEach(runtime -> runtime.chunks().cancelBackground());
        for (var owned : java.util.List.copyOf(states.values())) {
            if (owned.templateBorders != null) owned.templateBorders.cancel();
            if (owned.spatial != null) owned.spatial.handle().cancel();
            if (owned.preparation != null) owned.preparation.cancel();
            if (owned.acousticReady != null) {
                owned.acousticReady.cancel(false);
                owned.acousticReady = null;
                owned.acousticPreparation = null;
            }
            if (owned.match != null) owned.match.cancel();
            if (owned.prefetch != null) owned.prefetch.cancel();
            if (owned.cleanup != null) owned.cleanup.cancel();
            if (owned.portalValidation != null) owned.portalValidation.cancel();
        }
    }

    boolean shutdownSettled() {
        return states.values().stream().map(owned -> owned.spatial).filter(java.util.Objects::nonNull)
            .map(LobbyPreparationJob::handle).allMatch(owned -> owned.settled().isDone()
                && owned.workersFinished().isDone() && owned.artifactCleanup().isDone());
    }

    CompletableFuture<Void> closeChunks() { return preparation.close(); }

    void drainChunkSlice() { preparation.tick(Long.MIN_VALUE + ++drainSlice); }

    boolean advanceChunkShutdown(CompletableFuture<Void> geometryDrain) {
        drainChunkSlice();
        return geometryDrain.isDone();
    }

    boolean chunksRetired(String runtime) {
        var owned = states.get(runtime);
        return owned == null || owned.templateBorders == null && owned.chunksRetired();
    }

    void finishShutdown() {
        states.clear();
    }

    void tick(net.methanium.veiled.infrastructure.world.WorldWorkBudget budget) {
        spatialRuntimes.forEach((runtimeId, runtime) -> runtime.chunks().tick(runtimeId));
        int owners = states.size();
        while (owners-- > 0 && !states.isEmpty() && budget.tryProbe()) {
            var entry = states.firstEntry();
            var owned = entry.getValue();
            states.putLast(entry.getKey(), owned);
            var spatial = owned.spatial;
            if (spatial != null && !spatial.handle().terminal()) {
                try {
                    var runtime = spatial.runtime();
                    requireLease(runtime, runtime.purpose());
                    spatial.tick(preparation, artifactResidency, config.acousticSearchMode(), acousticRuntimeWorkers, spatialRuntimes, budget);
                } catch (RuntimeException failure) {
                    spatial.handle().fail(failure);
                    spatial.handle().cancel();
                }
            }
            var acousticPreparation = owned.acousticPreparation;
            if (acousticPreparation != null) acousticPreparation.run();
            var cleanup = owned.cleanup;
            if (cleanup != null) {
                cleanup.step(budget, config.preparationLimits().borderBlocksPerTick(), config.preparationLimits().borderNanosPerTick());
                if (owned.progress != null) owned.progress.accept(new MatchPreparationProgress(MatchPreparationStage.REMOVING_ROOM_BORDERS, cleanup.processed(), cleanup.total(), "removed=" + cleanup.removed()));
                if (cleanup.future().isDone() && owned.cleanup == cleanup) owned.cleanup = null;
            }
            var portalValidation = owned.portalValidation;
            if (portalValidation != null) {
                portalValidation.step(budget, config.preparationLimits().borderBlocksPerTick(), config.preparationLimits().borderNanosPerTick());
                if (owned.progress != null) owned.progress.accept(new MatchPreparationProgress(MatchPreparationStage.VALIDATING_PORTALS,
                    portalValidation.checked(), portalValidation.total(), ""));
                if (portalValidation.future().isDone() && owned.portalValidation == portalValidation) owned.portalValidation = null;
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
