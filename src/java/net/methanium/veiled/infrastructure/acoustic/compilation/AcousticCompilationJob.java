package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

public final class AcousticCompilationJob {
    public enum Phase { SCANNING, SEALED, BUILDING_ROOMS, COMPLETE, FAILED, CANCELLED }
    private final MapDefinition map;
    private boolean validateForPublication;
    private final java.util.function.Function<BlockPos, BlockState> blockState;
    private final AcousticBounds bounds;
    private final int denseCellCount;
    private AcousticSnapshotCapture capture;
    private Supplier<CompletableFuture<Void>> beforeCompile;
    private CompletableFuture<Void> compilePermit;
    private CapturedAcousticSections sealedSections;
    private BlockState[] cells;
    private final BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
    private final CompletableFuture<MapCompilationResult> future = new CompletableFuture<>();
    private Phase phase = Phase.SCANNING;
    private int scanIndex;
    record Compiled(MapCompilationResult result, net.methanium.veiled.debug.performance.PublicationReport report, long finishedAt) {}
    private CompletableFuture<Compiled> roomFuture;
    private ParallelMapCompilation parallel;
    private final CompletableFuture<Void> workerFinished = new CompletableFuture<>();
    private final java.util.concurrent.atomic.AtomicBoolean workerClaimed = new java.util.concurrent.atomic.AtomicBoolean();
    private java.util.concurrent.Future<?> roomTask;
    private final java.util.concurrent.Executor worker;
    private PreparationTrace trace = new PreparationTrace(java.util.UUID.randomUUID());
    private long captureQueued;
    private long captureOwnerNanos;
    private long captureWall;
    private final long captureStarted = System.nanoTime();
    private net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode navigationMode = net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode.DISABLED;
    private NavigationArtifactStore navigationStaging;
    private NavigationCompileSource navigationSource;
    private AcousticArtifactStore acousticStaging;
    private Callable<AcousticTopology> retainedAcoustics;
    private PartitionWindow partitions;
    private java.util.concurrent.Executor artifactIo;
    private java.util.function.Consumer<AutoCloseable> cleanupAdmission;
    private java.util.function.Consumer<AutoCloseable> ownedCleanupAdmission;
    private final java.util.List<CompletableFuture<Void>> cleanupReceipts = new java.util.ArrayList<>();
    private CompletableFuture<Void> cancelledDelivery = CompletableFuture.completedFuture(null);
    private final CompletableFuture<Void> deliveryFinished = new CompletableFuture<>();

    AcousticCompilationJob cleanupAdmission(java.util.function.Function<AutoCloseable, CompletableFuture<Void>> admission) {
        if (admission == null) return this;
        cleanupAdmission = resource -> admission.apply(resource);
        ownedCleanupAdmission = resource -> retainCleanup(admission.apply(resource));
        return this;
    }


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
        this(level, map, worker, navigationMode, worker);
    }

    AcousticCompilationJob(ServerLevel level, MapDefinition map, java.util.concurrent.Executor worker,
            NavigationPublicationMode navigationMode, java.util.concurrent.Executor captureWriter) {
        this(map, pos -> {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic compilation requires the server thread");
            return level.getBlockState(pos);
        }, level.getMinY(), level.getMaxY(), worker, false);
        capture = new AcousticSnapshotCapture(level, bounds, map.playArea(), captureWriter);
        artifactIo = captureWriter;
        this.navigationMode = navigationMode;
        cells = null;
    }

    AcousticCompilationJob captureColumns(AcousticSnapshotCapture.Columns columns) {
        capture.useColumns(columns);
        return this;
    }

    AcousticCompilationJob beforeCompile(Supplier<CompletableFuture<Void>> admission) {
        beforeCompile = admission;
        return this;
    }

    boolean hasIndependentCapture() {
        return compilePermit != null && compilePermit.isDone() && !compilePermit.isCompletedExceptionally();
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
        validateForPublication = value;
        if (capture != null) {
            capture.spool().useOpticalPalette(value
                ? new MapOpticalPaletteValidator(map.playArea(), bounds.minY(), bounds.maxY()) : null);
        }
        return this;
    }

    AcousticCompilationJob captureCredits(net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits credits) {
        capture.useCredits(credits);
        return this;
    }

    AcousticCompilationJob trace(PreparationTrace value) {
        trace = value;
        captureQueued = trace.now();
        return this;
    }

    AcousticCompilationJob stageNavigation(NavigationArtifactStore store, NavigationCompileSource source) {
        navigationStaging = store;
        navigationSource = source;
        return this;
    }

    AcousticCompilationJob partitions(PartitionWindow window) {
        partitions = window;
        return this;
    }

    AcousticCompilationJob stageAcoustics(AcousticArtifactStore store, Callable<AcousticTopology> retained) {
        retainedAcoustics = retained;
        acousticStaging = retained == null ? store : null;
        return this;
    }

    public CompletableFuture<MapCompilationResult> future() { return future; }
    public CompletableFuture<Void> workerFinished() { return workerFinished.copy(); }

    CompletableFuture<Void> ownershipSettled() {
        return CompletableFuture.allOf(workerFinished, deliveryFinished)
            .thenCompose(ignored -> cancelledDelivery)
            .thenCompose(ignored -> {
                synchronized (cleanupReceipts) {
                    return CompletableFuture.allOf(cleanupReceipts.toArray(CompletableFuture[]::new));
                }
            });
    }
    public Phase phase() { return phase; }
    public AcousticCompilationProgress progress() { return capture == null
        ? new AcousticCompilationProgress(phase, scanIndex, denseCellCount)
        : new AcousticCompilationProgress(phase, 0, denseCellCount, capture.processedSections(), capture.copiedSections(), capture.reusedSections(), capture.totalSections(), capture.waiting()); }

    void noteTickPressure() { if (capture != null) capture.noteTickPressure(); }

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
        if (phase == Phase.SEALED || phase == Phase.BUILDING_ROOMS) step(new AcousticCompilationBudget(1, 1));
    }

    void finishDelivery(Throwable failure) {
        if (failure == null) deliveryFinished.complete(null);
        else deliveryFinished.completeExceptionally(failure);
    }

    private void retainCleanup(CompletableFuture<Void> receipt) {
        synchronized (cleanupReceipts) {
            cleanupReceipts.add(receipt);
        }
    }

    public void step(AcousticCompilationBudget budget) {
        if (future.isDone()) return;
        try {
            switch (phase) {
                case SCANNING -> scan(budget);
                case SEALED -> {
                    if (compilePermit.isDone()) {
                        compilePermit.join();
                        startCompiler(sealedSections);
                        sealedSections = null;
                    }
                }
                case BUILDING_ROOMS -> {
                    if (workerFinished.isDone() && roomFuture.isDone()) {
                        var compiled = roomFuture.join();
                        try {
                            workerFinished.join();
                            if (capture != null && beforeCompile == null) capture.requireCurrentRevision();
                        } catch (RuntimeException failure) {
                            discardOnWorker(compiled.result());
                            throw failure;
                        }
                        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.retainPublication(compiled.report());
                        compiled.result().optionalNavigationFailure().ifPresent(failure ->
                            net.methanium.veiled.Veiled.LOGGER.warn("Optional navigation compilation failed for {}@{}: {}", map.id(), map.revision(), failure));
                        try (var span = trace.enter(PreparationTrace.Stage.COMPILE_ADOPTION, compiled.finishedAt(),
                                PreparationTrace.Stage.ACOUSTIC_VALIDATION, PreparationTrace.Stage.NAVIGATION_COMPILE)) {
                            phase = Phase.COMPLETE;
                            span.complete(1, 0);
                        }
                        future.complete(compiled.result().cleanupAdmission(cleanupAdmission));
                    }
                }
                default -> {}
            }
        } catch (RuntimeException failure) {
            phase = Phase.FAILED;
            if (roomTask == null && parallel == null) settleWorker(capture == null ? null : capture.spool(), workerFinished, false);
            future.completeExceptionally(failure);
        }
    }

    private void scan(AcousticCompilationBudget budget) {
        long started = System.nanoTime();
        if (capture != null) {
            boolean complete = capture.step(budget);
            captureOwnerNanos += System.nanoTime() - started;
            if (complete) {
                var sections = capture.finish();
                captureFinished();
                if (beforeCompile == null) {
                    startCompiler(sections);
                } else {
                    sealedSections = sections;
                    phase = Phase.SEALED;
                    compilePermit = beforeCompile.get();
                }
            }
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
            captureFinished();
            startCompiler(java.util.Map.of());
        }
    }

    private void captureFinished() {
        captureWall = System.nanoTime() - captureStarted;
        net.methanium.veiled.Veiled.LOGGER.info("Map {} section capture completed in {} ms", map.id(), captureWall / 1_000_000);
        trace.capture(captureQueued, captureOwnerNanos, capture == null ? scanIndex : capture.captureOperations(),
            capture == null ? 0 : capture.copiedSections(), capture == null ? 0 : capture.reusedSections(),
            capture == null ? 0 : capture.batchAllowance());
        if (capture != null) capture.spool().traceEncoding(trace);
    }

    private void startCompiler(java.util.Map<Long, AcousticSectionSnapshot> sections) {
        BlockState[] capturedCells = cells;
        MapDefinition definition = map;
        AcousticBounds capturedBounds = bounds;
        var policy = navigationMode;
        var staging = navigationStaging;
        var source = navigationSource;
        var acoustics = acousticStaging;
        var cleanupAdmission = ownedCleanupAdmission;
        boolean validatePublication = validateForPublication;
        boolean authoredPaths = source == null ? definition.paths().hasAuthoredIntent() : source.hasAuthoredIntent();
        long captureWall = this.captureWall;
        long copied = capture == null ? 0 : capture.copiedSections(), reused = capture == null ? 0 : capture.reusedSections();
        var preparation = trace;
        long queuedAt = preparation.now();
        long submitted = System.nanoTime();
        var completion = new CompletableFuture<Compiled>();
        roomFuture = completion;
        var capturedSpool = capture == null ? null : capture.spool();
        if (retainedAcoustics != null && (staging == null || policy == NavigationPublicationMode.DISABLED)) {
            throw requiredNavigationUnavailable();
        }
        if (validatePublication && (acoustics != null || retainedAcoustics != null) && staging != null
                && sections instanceof CapturedAcousticSections captured
                && (policy != NavigationPublicationMode.DISABLED || partitions != null && !authoredPaths)) {
            var mode = authoredPaths ? NavigationPublicationMode.REQUIRED : policy;
            parallel = new ParallelMapCompilation(worker, acoustics, retainedAcoustics, staging, definition, capturedBounds, captured,
                capturedSpool, mode, preparation, captureWall, copied, reused, partitions, source, cleanupAdmission);
            roomFuture = parallel.result();
            var settled = workerFinished;
            parallel.finished().whenComplete((ignored, failure) -> {
                if (failure == null) settled.complete(null);
                else settled.completeExceptionally(failure);
            });
            phase = Phase.BUILDING_ROOMS;
            return;
        }
        if (retainedAcoustics != null) throw new IllegalStateException("Navigation-only compilation requires detached capture");
        // Capture only detached inputs. The worker must not retain this job or its live-world reader.
        var task = new java.util.concurrent.FutureTask<Void>(() -> {
            MapCompilationResult result = null;
            AcousticTopology stagedAcoustics = null;
            try {
                long workerStarted = System.nanoTime();
                var completed = java.util.EnumSet.noneOf(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.class);
                AcousticTopology topology;
                try (var span = preparation.enter(PreparationTrace.Stage.ACOUSTIC_COMPILE, queuedAt,
                        PreparationTrace.Stage.CAPTURE, PreparationTrace.Stage.CAPTURE_ENCODING)) {
                    if (validatePublication && acoustics != null && sections instanceof CapturedAcousticSections captured) {
                        topology = acoustics.compilePaged(definition, capturedBounds, captured, AcousticCompilationJob::checkCancelled);
                        stagedAcoustics = topology;
                    } else {
                        topology = AcousticTopologyCompiler.compile(definition, capturedBounds, sections, capturedCells);
                    }
                    span.complete(topology.paged() ? topology.pageCount() : 1, 0);
                }
                catch (net.methanium.veiled.map.validation.MapCompilationException failure) {
                    throw failure.withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.TOPOLOGY, completed);
                }
                completed.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.TOPOLOGY);
                long acousticFinished = System.nanoTime();
                long navigationQueued = preparation.now();
                try (var span = preparation.enter(PreparationTrace.Stage.NAVIGATION_COMPILE, navigationQueued,
                        PreparationTrace.Stage.ACOUSTIC_COMPILE)) {
                    var mode = capturedCells == null ? policy : NavigationPublicationMode.DISABLED;
                    if (validatePublication && authoredPaths) {
                        if (mode == NavigationPublicationMode.DISABLED || staging == null) {
                            throw requiredNavigationUnavailable();
                        }
                        mode = NavigationPublicationMode.REQUIRED;
                    }
                    if (mode == NavigationPublicationMode.REQUIRED && staging == null) throw requiredNavigationUnavailable();
                    var rooms = topology;
                    result = new MapCompilationResult(topology, staging == null ? MapCompilationResult.NavigationProduct.absent()
                        : MapCompilationResult.compileNavigation(mode, () -> staging.prepare(new CapturedMapGeometry(definition, sections),
                            source, rooms::roomOnWorker, AcousticCompilationJob::checkCancelled)));
                    result.cleanupAdmission(cleanupAdmission);
                    if (result.optionalNavigationFailure().isEmpty()) span.complete(result.hasNavigationOutput() ? 1 : 0, 0);
                } catch (net.methanium.veiled.map.validation.MapCompilationException failure) {
                    throw failure.withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.NAVIGATION, completed);
                }
                if (result.hasNavigationOutput()) completed.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.NAVIGATION);
                long validationQueued = preparation.now();
                if (validatePublication) try (var span = preparation.enter(PreparationTrace.Stage.ACOUSTIC_VALIDATION, validationQueued,
                        PreparationTrace.Stage.ACOUSTIC_COMPILE, PreparationTrace.Stage.NAVIGATION_COMPILE)) {
                    var validation = new AcousticMapValidator().validate(definition, result.topology());
                    if (!validation.valid()) throw new net.methanium.veiled.map.validation.MapCompilationException(validation.issues())
                        .withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.ACOUSTIC_VALIDATION, completed);
                    span.complete(1, 0);
                }
                var report = new net.methanium.veiled.debug.performance.PublicationReport(definition.id(), definition.revision(),
                    captureWall, workerStarted - submitted, acousticFinished - workerStarted, System.nanoTime() - acousticFinished,
                    copied, reused, 0,
                    result.optionalNavigationFailure().orElse(null), 0, false);
                if (capturedSpool != null) {
                    result.opticalReport(capturedSpool.opticalReport());
                    capturedSpool.retireOnWorker().join();
                }
                if (completion.complete(new Compiled(result, report, preparation.now()))) {
                    result = null;
                    stagedAcoustics = null;
                }
            }
            catch (Throwable failure) { completion.completeExceptionally(failure); }
            finally {
                if (result != null) result.discard(cleanupAdmission);
                else discard(stagedAcoustics, cleanupAdmission);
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
        if (compiled != null && !compiled.cancel(false) && !compiled.isCompletedExceptionally()) {
            cancelledDelivery = new CompletableFuture<>();
            workerFinished.whenComplete((ignored, failure) -> {
                try {
                    discardOnWorker(compiled.join().result());
                    cancelledDelivery.complete(null);
                } catch (RuntimeException cleanupFailure) {
                    cancelledDelivery.completeExceptionally(cleanupFailure);
                }
            });
        }
        if (parallel != null) parallel.cancel();
        else {
            if (roomTask != null) roomTask.cancel(true);
            if (workerClaimed.compareAndSet(false, true)) settleWorker(capture == null ? null : capture.spool(), workerFinished, false);
        }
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

    private static net.methanium.veiled.map.validation.MapCompilationException requiredNavigationUnavailable() {
        return new net.methanium.veiled.map.validation.MapCompilationException(
            new net.methanium.veiled.map.validation.ValidationIssue(net.methanium.veiled.map.validation.IssueSeverity.ERROR,
                "map.paths.publication_requires_navigation", "paths"));
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Map compilation cancelled");
    }

    void discardOnWorker(MapCompilationResult result) {
        if (ownedCleanupAdmission != null) {
            result.discard(ownedCleanupAdmission);
            return;
        }
        var cleanup = new CompletableFuture<Void>();
        retainCleanup(cleanup);
        Runnable close = () -> {
            try {
                result.close();
                cleanup.complete(null);
            } catch (Exception failure) {
                cleanup.completeExceptionally(failure);
            }
        };
        if (artifactIo == null) close.run();
        else try { artifactIo.execute(close); }
        catch (java.util.concurrent.RejectedExecutionException rejected) { close.run(); }
    }

    private static void discard(AcousticTopology topology, java.util.function.Consumer<AutoCloseable> cleanupAdmission) {
        if (topology == null) return;
        try { topology.close(); }
        catch (java.io.IOException failure) {
            new net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal(java.util.List.of(topology))
                .retainAfterFailure(failure, cleanupAdmission);
            net.methanium.veiled.Veiled.LOGGER.warn("Could not remove uncommitted acoustic staging", failure);
        }
    }
}
