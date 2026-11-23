package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;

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
    private final AcousticGrid grid;
    private AcousticSnapshotCapture capture;
    private BlockState[] cells;
    private final BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
    private final CompletableFuture<AcousticTopology> future = new CompletableFuture<>();
    private Phase phase = Phase.SCANNING;
    private int scanIndex;
    private record Compiled(MapCompilationResult result, net.methanium.veiled.debug.performance.PublicationReport report) {}
    private CompletableFuture<Compiled> roomFuture;
    private final CompletableFuture<Void> workerFinished = new CompletableFuture<>();
    private java.util.concurrent.Future<?> roomTask;
    private final java.util.concurrent.Executor worker;
    private final long captureStarted = System.nanoTime();
    private net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode = net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED;
    private NavigationArtifactStore navigationStaging;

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
        capture = new AcousticSnapshotCapture(level, grid, map.playArea());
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
        var bounds = map.verticalBounds().clampedTo(worldMinY, worldMaxY);
        grid = new AcousticGrid(Mth.floor(area.bounds().minX()), Mth.floor(area.bounds().maxX()),
            bounds.minY(), bounds.maxY(), Mth.floor(area.bounds().minZ()), Mth.floor(area.bounds().maxZ()));
        cells = captureCells ? new BlockState[grid.cellCount()] : null;
    }

    public AcousticCompilationJob validateForPublication(boolean value) {
        if (phase != Phase.SCANNING) throw new IllegalStateException("Compilation already started");
        validateForPublication = value; return this;
    }

    AcousticCompilationJob stageNavigation(NavigationArtifactStore store) {
        navigationStaging = store;
        return this;
    }

    public CompletableFuture<AcousticTopology> future() { return future; }
    public CompletableFuture<Void> workerFinished() { return workerFinished.copy(); }
    public Phase phase() { return phase; }
    public AcousticCompilationProgress progress() { return capture == null
        ? new AcousticCompilationProgress(phase, scanIndex, grid.cellCount())
        : new AcousticCompilationProgress(phase, 0, grid.cellCount(), capture.processedSections(), capture.copiedSections(), capture.reusedSections(), capture.totalSections()); }

    long capturedWork() { return capture == null ? scanIndex : capture.copiedSections() * 4096L; }
    public record CaptureWork(int copiedSections, long elapsedNanos) {}
    public CaptureWork captureStep(int sections, long nanos) {
        int before = capture == null ? 0 : capture.copiedSections();
        long started = System.nanoTime();
        if (phase == Phase.SCANNING && sections > 0 && nanos > 0) step(new AcousticCompilationBudget(
            (int) Math.min(Integer.MAX_VALUE, sections * 4096L), nanos));
        return new CaptureWork(capture == null ? 0 : capture.copiedSections() - before, System.nanoTime() - started);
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
                    if (roomFuture.isDone()) {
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
            if (roomTask == null) workerFinished.complete(null);
            future.completeExceptionally(failure);
        }
    }

    private void scan(AcousticCompilationBudget budget) {
        long started = System.nanoTime();
        if (capture != null) {
            boolean complete = capture.step(budget);
            scanIndex = (int) (capture.progress() * grid.cellCount());
            if (complete) startCompiler();
            return;
        }
        int remaining = budget.maxScanCells();
        while (remaining-- > 0 && scanIndex < grid.cellCount()
                && System.nanoTime() - started < budget.scanNanosPerTick()) {
            int index = scanIndex++;
            int x = grid.xAt(index), y = grid.yAt(index), z = grid.zAt(index);
            if (!map.playArea().contains(x, z)) continue;
            mutable.set(x, y, z);
            BlockState state = blockState.apply(mutable);
            cells[index] = state;
        }
        if (scanIndex == grid.cellCount()) {
            startCompiler();
        }
    }

    private void startCompiler() {
        net.methanium.veiled.Veiled.LOGGER.info("Map {} section capture completed in {} ms", map.id(), (System.nanoTime() - captureStarted) / 1_000_000.0);
        var sections = capture == null ? java.util.Map.<Long, AcousticSectionSnapshot>of() : capture.finish();
        BlockState[] capturedCells = cells;
        MapDefinition definition = map;
        AcousticGrid bounds = grid;
        var policy = navigationMode;
        var staging = navigationStaging;
        boolean validatePublication = validateForPublication;
        long captureWall = System.nanoTime() - captureStarted;
        int copied = capture == null ? 0 : capture.copiedSections(), reused = capture == null ? 0 : capture.reusedSections();
        long submitted = System.nanoTime();
        var completion = new CompletableFuture<Compiled>();
        roomFuture = completion;
        // Capture only detached inputs. The worker must not retain this job or its live-world reader.
        var task = new java.util.concurrent.FutureTask<Void>(() -> {
            StagedNavigationArtifact staged = null;
            try {
                long workerStarted = System.nanoTime();
                var completed = java.util.EnumSet.noneOf(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.class);
                AcousticTopology topology;
                try { topology = AcousticTopologyCompiler.compile(definition, bounds, sections, capturedCells); }
                catch (net.methanium.veiled.map.validation.MapCompilationException failure) {
                    throw failure.withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.TOPOLOGY, completed);
                }
                completed.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.TOPOLOGY);
                long acousticFinished = System.nanoTime();
                MapCompilationResult result;
                try {
                    var mode = capturedCells == null ? policy : NavigationPublicationMode.DISABLED;
                    if (validatePublication && !definition.paths().points().isEmpty()) {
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
                if (completion.complete(new Compiled(result, report))) staged = null;
            }
            catch (Throwable failure) { completion.completeExceptionally(failure); }
            finally { discard(staged); }
            return null;
        });
        roomTask = task;
        try {
            worker.execute(() -> {
                try {
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordQueueWait(
                        net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_CLASSIFY, System.nanoTime() - submitted);
                    task.run();
                } finally { workerFinished.complete(null); }
            });
        } catch (RuntimeException failure) {
            workerFinished.complete(null);
            throw failure;
        }
        cells = null;
        phase = Phase.BUILDING_ROOMS;
    }

    public void cancel() {
        if (future.isDone()) return;
        phase = Phase.CANCELLED;
        if (roomTask != null) roomTask.cancel(true);
        else workerFinished.complete(null);
        if (roomFuture != null && !roomFuture.cancel(false) && !roomFuture.isCompletedExceptionally())
            discard(roomFuture.join().result().topology().stagedNavigation());
        future.completeExceptionally(new CancellationException("Acoustic runtime released"));
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Navigation compilation cancelled");
    }

    private static void discard(StagedNavigationArtifact artifact) {
        if (artifact == null) return;
        try { artifact.close(); }
        catch (java.io.IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not remove uncommitted navigation staging", failure);
        }
    }
}
