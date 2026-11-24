package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationGraphCompiler;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.StagedNavigationArtifact;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

public final class AcousticCompilationJob {
    public enum Phase { SCANNING, BUILDING_ROOMS, COMPLETE, FAILED, CANCELLED }
    private final MapDefinition map;
    private boolean validateForPublication;
    private final java.util.function.Function<BlockPos, BlockState> blockState;
    private final AcousticBounds bounds;
    private final int denseCellCount;
    private AcousticSnapshotCapture capture;
    private BlockState[] cells;
    private final BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
    private final CompletableFuture<AcousticTopology> future = new CompletableFuture<>();
    private Phase phase = Phase.SCANNING;
    private int scanIndex;
    private record Compiled(MapCompilationResult result, net.methanium.veiled.debug.performance.PublicationReport report) {}
    private CompletableFuture<Compiled> roomFuture;
    private final CompletableFuture<Void> workerFinished = new CompletableFuture<>();
    private final java.util.concurrent.atomic.AtomicBoolean workerClaimed = new java.util.concurrent.atomic.AtomicBoolean();
    private java.util.concurrent.Future<?> roomTask;
    private final java.util.concurrent.Executor worker;
    private final long captureStarted = System.nanoTime();
    private net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode = net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED;
    private NavigationArtifactStore navigationStaging;
    private AcousticArtifactStore acousticStaging;

    public AcousticCompilationJob(ServerLevel level, MapDefinition map) {
        this(level, map, java.util.concurrent.ForkJoinPool.commonPool());
    }

    public AcousticCompilationJob(ServerLevel level, MapDefinition map, java.util.concurrent.Executor worker) {
        this(level, map, worker, false);
    }
    public AcousticCompilationJob(ServerLevel level, MapDefinition map, java.util.concurrent.Executor worker, boolean compileNavigation) {
        this(level, map, worker, compileNavigation ? net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.REQUIRED
            : net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED);
    }
    public AcousticCompilationJob(ServerLevel level, MapDefinition map, java.util.concurrent.Executor worker,
            net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode) {
        this(map, pos -> {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic compilation requires the server thread");
            return level.getBlockState(pos);
        }, level.getMinY(), level.getMaxY(), worker, false);
        capture = new AcousticSnapshotCapture(level, bounds, map.playArea(), worker);
        this.navigationMode = navigationMode;
        cells = null;
    }

    AcousticCompilationJob(MapDefinition map, java.util.function.Function<BlockPos, BlockState> blockState,
            int worldMinY, int worldMaxY) {
        this(map, blockState, worldMinY, worldMaxY, Runnable::run);
    }

    AcousticCompilationJob(MapDefinition map, java.util.function.Function<BlockPos, BlockState> blockState,
            int worldMinY, int worldMaxY, java.util.concurrent.Executor worker) {
        this(map, blockState, worldMinY, worldMaxY, worker, true);
    }

    private AcousticCompilationJob(MapDefinition map, java.util.function.Function<BlockPos, BlockState> blockState,
            int worldMinY, int worldMaxY, java.util.concurrent.Executor worker, boolean captureCells) {
        this.map = map;
        this.blockState = blockState;
        this.worker = worker;
        var area = map.playArea();
        var vertical = map.verticalBounds().clampedTo(worldMinY, worldMaxY);
        bounds = new AcousticBounds(Mth.floor(area.bounds().minX()), Mth.floor(area.bounds().maxX()),
            vertical.minY(), vertical.maxY(), Mth.floor(area.bounds().minZ()), Mth.floor(area.bounds().maxZ()));
        denseCellCount = captureCells ? bounds.denseCellCount() : 0;
        cells = captureCells ? new BlockState[denseCellCount] : null;
    }

    public AcousticCompilationJob validateForPublication(boolean value) {
        if (phase != Phase.SCANNING) throw new IllegalStateException("Compilation already started");
        validateForPublication = value; return this;
    }

    AcousticCompilationJob stageNavigation(NavigationArtifactStore store) {
        navigationStaging = store;
        return this;
    }

    AcousticCompilationJob stageAcoustics(AcousticArtifactStore store) {
        acousticStaging = store;
        return this;
    }

    public CompletableFuture<AcousticTopology> future() { return future; }
    public CompletableFuture<Void> workerFinished() { return workerFinished.copy(); }
    public Phase phase() { return phase; }
    public AcousticCompilationProgress progress() { return capture == null
        ? new AcousticCompilationProgress(phase, scanIndex, denseCellCount)
        : new AcousticCompilationProgress(phase, 0, denseCellCount, capture.processedSections(), capture.copiedSections(), capture.reusedSections(), capture.totalSections()); }

    long capturedWork() { return capture == null ? scanIndex : capture.captureOperations() * 4096L; }
    public record CaptureWork(int copiedSections, long elapsedNanos) {}
    public CaptureWork captureStep(int sections, long nanos) {
        long before = capture == null ? 0 : capture.copiedSections();
        long started = System.nanoTime();
        if (phase == Phase.SCANNING && sections > 0 && nanos > 0) step(new AcousticCompilationBudget(
            (int) Math.min(Integer.MAX_VALUE, sections * 4096L), nanos));
        return new CaptureWork(capture == null ? 0 : Math.toIntExact(capture.copiedSections() - before), System.nanoTime() - started);
    }
    public void poll() {
        if (phase == Phase.BUILDING_ROOMS) step(new AcousticCompilationBudget(1, 1));
    }

    public void step(AcousticCompilationBudget budget) {
        if (future.isDone()) return;
        try {
            switch (phase) {
                case SCANNING -> scan(budget);
                case BUILDING_ROOMS -> {
                    if (workerFinished.isDone() && roomFuture.isDone()) {
                        workerFinished.join();
                        var compiled = roomFuture.join();
                        AcousticTopology topology = compiled.result().topology();
                        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.retainPublication(compiled.report());
                        if (compiled.result().optionalNavigationFailure() != null)
                            net.methanium.veiled.Veiled.LOGGER.warn("Optional navigation compilation failed for {}@{}: {}", map.id(), map.revision(), compiled.result().optionalNavigationFailure());
                        phase = Phase.COMPLETE;
                        future.complete(topology);
                    }
                }
                default -> {}
            }
        } catch (RuntimeException failure) {
            phase = Phase.FAILED;
            if (roomTask == null) settleWorker(capture == null ? null : capture.spool(), workerFinished, false);
            future.completeExceptionally(failure);
        }
    }

    private void scan(AcousticCompilationBudget budget) {
        long started = System.nanoTime();
        if (capture != null) {
            boolean complete = capture.step(budget);
            if (complete) startCompiler();
            return;
        }
        int remaining = budget.maxScanCells();
        while (remaining-- > 0 && scanIndex < denseCellCount
                && System.nanoTime() - started < budget.scanNanosPerTick()) {
            int index = scanIndex++;
            int x = bounds.xAt(index), y = bounds.yAt(index), z = bounds.zAt(index);
            if (!map.playArea().contains(x, z)) continue;
            mutable.set(x, y, z);
            BlockState state = blockState.apply(mutable);
            cells[index] = state;
        }
        if (scanIndex == denseCellCount) {
            startCompiler();
        }
    }

    private void startCompiler() {
        net.methanium.veiled.Veiled.LOGGER.info("Map {} section capture completed in {} ms", map.id(), (System.nanoTime() - captureStarted) / 1_000_000.0);
        var sections = capture == null ? java.util.Map.<Long, AcousticSectionSnapshot>of() : capture.finish();
        BlockState[] capturedCells = cells;
        MapDefinition definition = map;
        AcousticBounds capturedBounds = bounds;
        var policy = navigationMode;
        var staging = navigationStaging;
        var acoustics = acousticStaging;
        boolean validatePublication = validateForPublication;
        long captureWall = System.nanoTime() - captureStarted;
        long copied = capture == null ? 0 : capture.copiedSections(), reused = capture == null ? 0 : capture.reusedSections();
        long submitted = System.nanoTime();
        var completion = new CompletableFuture<Compiled>();
        roomFuture = completion;
        var capturedSpool = capture == null ? null : capture.spool();
        // Capture only detached inputs. The worker must not retain this job or its live-world reader.
        var task = new java.util.concurrent.FutureTask<Void>(() -> {
            StagedNavigationArtifact staged = null;
            AcousticTopology stagedAcoustics = null;
            try {
                long workerStarted = System.nanoTime();
                var completed = java.util.EnumSet.noneOf(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.class);
                AcousticTopology topology;
                try {
                    if (validatePublication && acoustics != null && sections instanceof CapturedAcousticSections captured) {
                        topology = acoustics.compilePaged(definition, capturedBounds, captured, AcousticCompilationJob::checkCancelled);
                        stagedAcoustics = topology;
                    } else {
                        topology = AcousticTopologyCompiler.compile(definition, capturedBounds, sections, capturedCells);
                    }
                }
                catch (net.methanium.veiled.map.validation.MapCompilationException failure) {
                    throw failure.withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.TOPOLOGY, completed);
                }
                completed.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.TOPOLOGY);
                long acousticFinished = System.nanoTime();
                MapCompilationResult result;
                try {
                    var mode = capturedCells == null ? policy : NavigationPublicationMode.DISABLED;
                    if (validatePublication && definition.paths().hasAuthoredIntent()) {
                        if (mode == NavigationPublicationMode.DISABLED || staging == null) {
                            throw new net.methanium.veiled.map.validation.MapCompilationException(
                                new net.methanium.veiled.map.validation.ValidationIssue(net.methanium.veiled.map.validation.IssueSeverity.ERROR,
                                    "map.paths.publication_requires_navigation", "paths"));
                        }
                        mode = NavigationPublicationMode.REQUIRED;
                    }
                    result = staging == null
                        ? MapCompilationResult.compile(topology, mode,
                            () -> NavigationGraphCompiler.compileWithStats(new CapturedMapGeometry(definition, sections)))
                        : MapCompilationResult.compilePaged(topology, mode, staging,
                            new CapturedMapGeometry(definition, sections), AcousticCompilationJob::checkCancelled);
                } catch (net.methanium.veiled.map.validation.MapCompilationException failure) {
                    throw failure.withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.NAVIGATION, completed);
                }
                staged = result.topology().stagedNavigation();
                if (result.topology().hasNavigationOutput()) completed.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.NAVIGATION);
                if (validatePublication) {
                    var validation = new AcousticMapValidator().validate(definition, result.topology());
                    if (!validation.valid()) throw new net.methanium.veiled.map.validation.MapCompilationException(validation.issues())
                        .withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.ACOUSTIC_VALIDATION, completed);
                }
                var report = new net.methanium.veiled.debug.performance.PublicationReport(definition.id(), definition.revision(),
                    captureWall, workerStarted - submitted, acousticFinished - workerStarted, System.nanoTime() - acousticFinished,
                    copied, reused, result.navigation() == null ? null : result.navigation().stats(), 0,
                    result.optionalNavigationFailure(), 0, false);
                if (capturedSpool != null) capturedSpool.retireOnWorker().join();
                if (completion.complete(new Compiled(result, report))) {
                    staged = null;
                    stagedAcoustics = null;
                }
            }
            catch (Throwable failure) { completion.completeExceptionally(failure); }
            finally {
                discard(stagedAcoustics);
                discard(staged);
            }
            return null;
        });
        roomTask = task;
        var claimed = workerClaimed;
        var settled = workerFinished;
        try {
            worker.execute(() -> {
                if (!claimed.compareAndSet(false, true)) return;
                try {
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordQueueWait(
                        net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_CLASSIFY, System.nanoTime() - submitted);
                    task.run();
                } finally {
                    settleWorker(capturedSpool, settled, true);
                }
            });
        } catch (RuntimeException failure) {
            if (claimed.compareAndSet(false, true)) settleWorker(capturedSpool, settled, false);
            throw failure;
        }
        cells = null;
        phase = Phase.BUILDING_ROOMS;
    }

    public void cancel() {
        if (future.isDone()) return;
        phase = Phase.CANCELLED;
        var compiled = roomFuture;
        if (compiled != null && !compiled.cancel(false) && !compiled.isCompletedExceptionally())
            workerFinished.thenRun(() -> {
                var topology = compiled.join().result().topology();
                discard(topology.stagedNavigation());
                discard(topology);
            });
        if (roomTask != null) roomTask.cancel(true);
        if (workerClaimed.compareAndSet(false, true)) settleWorker(capture == null ? null : capture.spool(), workerFinished, false);
        future.completeExceptionally(new CancellationException("Acoustic runtime released"));
    }

    private static void settleWorker(AcousticCaptureSpool spool, CompletableFuture<Void> settled, boolean onWorker) {
        if (spool == null) {
            settled.complete(null);
            return;
        }
        var retirement = onWorker ? spool.retireOnWorker() : spool.retireAsync();
        retirement.whenComplete((ignored, failure) -> {
            if (failure == null) settled.complete(null);
            else settled.completeExceptionally(failure);
        });
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Map compilation cancelled");
    }

    private static void discard(AcousticTopology topology) {
        if (topology == null) return;
        try { topology.close(); }
        catch (java.io.IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not remove uncommitted acoustic staging", failure);
        }
    }

    private static void discard(StagedNavigationArtifact artifact) {
        if (artifact == null) return;
        try { artifact.close(); }
        catch (java.io.IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not remove uncommitted navigation staging", failure);
        }
    }
}
