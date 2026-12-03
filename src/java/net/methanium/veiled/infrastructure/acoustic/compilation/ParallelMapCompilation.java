package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.io.IOException;
import java.util.EnumSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PublicationReport;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore.IndexedSource;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.StagedShardedPhysicalNavigation;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Stage;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.map.authoring.diagnostic.ValidationPass;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.MapCompilationException;

final class ParallelMapCompilation {
    private record Outcome<T>(T value, Throwable failure, long queueNanos, long wallNanos) {}
    private record Acoustics(AcousticTopology topology, MapCompilationException invalid) {}

    private final java.util.function.Consumer<AutoCloseable> cleanupAdmission;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final Task<Acoustics> acoustic;
    private final Task<IndexedSource> navigationInput;
    private final Task<MapCompilationResult.NavigationProduct> navigation;
    private final CompletableFuture<AcousticCompilationJob.Compiled> result;
    private final CompletableFuture<Void> finished;

    ParallelMapCompilation(Executor worker, Executor artifactIo, AcousticArtifactStore acousticStore, NavigationArtifactStore navigationStore,
            MapDefinition definition, AcousticBounds bounds, CapturedAcousticSections sections, AcousticCaptureSpool spool,
            NavigationPublicationMode mode, PreparationTrace trace, long captureWall, long copied, long reused,
            PartitionWindow partitions, NavigationCompileSource source) {
        this(worker, artifactIo, acousticStore, navigationStore, definition, bounds, sections, spool, mode, trace,
            captureWall, copied, reused, partitions, source, null);
    }

    ParallelMapCompilation(Executor worker, Executor artifactIo, AcousticArtifactStore acousticStore, NavigationArtifactStore navigationStore,
            MapDefinition definition, AcousticBounds bounds, CapturedAcousticSections sections, AcousticCaptureSpool spool,
            NavigationPublicationMode mode, PreparationTrace trace, long captureWall, long copied, long reused,
            PartitionWindow partitions, NavigationCompileSource source, java.util.function.Consumer<AutoCloseable> cleanupAdmission) {
        this.cleanupAdmission = cleanupAdmission;
        long queuedAt = trace.now();
        var geometry = new CapturedMapGeometry(definition, sections);
        boolean buildsAcoustics = acousticStore != null;
        acoustic = buildsAcoustics && partitions == null ? new Task<>() : null;
        boolean buildsNavigation = mode != NavigationPublicationMode.DISABLED;
        navigationInput = buildsNavigation && (source != null || partitions != null) ? new Task<>() : null;
        navigation = new Task<>();
        long acousticUnits = buildsAcoustics ? 1 + (partitions == null ? 0 : sections.sectionCount()) : 0;
        trace.beginCompilation(acousticUnits + (buildsNavigation ? 1 : 0)
            + (navigationInput != null ? sections.sectionCount() : 0));
        var acousticResult = acoustic == null ? new CompletableFuture<Outcome<Acoustics>>() : acoustic.result;
        var navigationResult = navigationInput == null ? navigation.result : navigationInput.result.thenCompose(indexed -> {
            if (indexed.failure() != null) {
                return CompletableFuture.completedFuture(new Outcome<MapCompilationResult.NavigationProduct>(
                    null, indexed.failure(), indexed.queueNanos(), indexed.wallNanos()));
            }
            var input = indexed.value();
            long physicalStarted = System.nanoTime();
            return trace.await(Stage.NAVIGATION_PHYSICAL, input == null ? Stage.CAPTURE : Stage.NAVIGATION_SOURCE_INDEX,
                () -> navigationStore.preparePhysical(geometry, input, worker, artifactIo, this::checkpoint,
                    cleanupAdmission, partitions, trace))
                .handle((physical, failure) -> {
                    long physicalWall = System.nanoTime() - physicalStarted;
                    if (failure != null) {
                        var cause = failure instanceof CompletionException wrapped ? wrapped.getCause() : failure;
                        return failedNavigation(mode, cause, 0, physicalWall);
                    }
                    if (input == null) {
                        long sealQueued = trace.now();
                        navigation.submit(worker, () -> compileNavigation(mode, sections, trace, Stage.NAVIGATION_SEAL, sealQueued,
                            () -> navigationStore.sealPrepared(physical, this::checkpoint), Stage.NAVIGATION_PHYSICAL));
                    }
                    var sealed = input == null ? navigation.result
                        : compileWitnesses(worker, artifactIo, navigationStore, input, physical, mode, sections, trace);
                    return sealed.thenApply(compiled -> release(physical, compiled, 0, physicalWall));
                }).thenCompose(compiled -> compiled)
                .thenApply(compiled -> release(input, compiled, indexed.queueNanos(), indexed.wallNanos()));
        });
        result = new CompletableFuture<>();
        var acousticsDone = acousticResult.thenApply(outcome -> {
            if (buildsAcoustics && outcome.failure() == null) trace.compiled(1);
            return outcome;
        });
        var navigationDone = navigationResult.thenApply(outcome -> {
            if (buildsNavigation && outcome.failure() == null) trace.compiled(1);
            return outcome;
        });
        finished = acousticsDone.thenCombine(navigationDone, Pair::new).thenCompose(pair ->
            spool.retireAsync().handle((ignored, retirementFailure) -> {
                var acousticOutput = pair.acoustic().value();
                var navigationOutput = pair.navigation().value();
                var failure = compilationFailure(pair);
                if (failure == null) failure = retirementFailure;
                if (cancelled.get() && failure == null) failure = new CancellationException("Map compilation cancelled");
                if (failure == null) {
                    var products = acousticOutput == null ? MapCompilationResult.reusingAcoustics(navigationOutput)
                        : new MapCompilationResult(acousticOutput.topology(), navigationOutput);
                    products.cleanupAdmission(cleanupAdmission);
                    products.opticalReport(spool.opticalReport());
                    var report = new PublicationReport(definition.id(), definition.revision(), captureWall,
                        Math.max(pair.acoustic().queueNanos(), pair.navigation().queueNanos()), pair.acoustic().wallNanos(),
                        pair.navigation().wallNanos(), copied, reused, navigationOutput.stats().orElse(null), 0,
                        navigationOutput.optionalFailure().orElse(null), 0, false);
                    if (!result.complete(new AcousticCompilationJob.Compiled(products, report, trace.now()))) products.discard();
                } else {
                    discard(acousticOutput, navigationOutput, failure);
                    result.completeExceptionally(failure);
                }
                return null;
            }));
        if (acoustic != null) {
            acoustic.submit(worker, () -> compileAcoustics(acousticStore, definition, bounds, sections, trace, queuedAt));
        } else if (buildsAcoustics) {
            try {
                acousticStore.compilePagedAsync(definition, bounds, sections, partitions, trace, this::checkpoint,
                    topology -> validate(definition, topology, trace, Stage.ACOUSTIC_RECONCILIATION)).whenComplete((output, failure) -> {
                    if (failure instanceof CompletionException wrapped && wrapped.getCause() != null) failure = wrapped.getCause();
                    long queueNanos = trace.acousticPartitions().initialQueueNanos();
                    acousticResult.complete(new Outcome<>(output, failure, queueNanos, trace.now() - queuedAt - queueNanos));
                });
            } catch (RuntimeException failure) {
                acousticResult.complete(new Outcome<>(null, failure, 0, trace.now() - queuedAt));
            }
        } else {
            acousticResult.complete(new Outcome<>(null, null, 0, 0));
        }
        if (mode == NavigationPublicationMode.DISABLED) {
            navigation.result.complete(new Outcome<>(MapCompilationResult.NavigationProduct.absent(), null, 0, 0));
        } else if (navigationInput != null) {
            navigationInput.submit(artifactIo, () -> {
                if (source == null) return null;
                try (var span = trace.enter(Stage.NAVIGATION_SOURCE_INDEX, queuedAt, Stage.CAPTURE)) {
                    var indexed = navigationStore.indexSource(geometry, source, this::checkpoint);
                    span.complete(1, 0);
                    return indexed;
                }
            });
        } else {
            navigation.submit(worker, () -> compileNavigation(mode, sections, trace, Stage.NAVIGATION_COMPILE, queuedAt,
                () -> navigationStore.prepare(geometry, this::checkpoint), Stage.CAPTURE, Stage.CAPTURE_ENCODING));
        }
    }

    private CompletableFuture<Outcome<MapCompilationResult.NavigationProduct>> compileWitnesses(Executor worker, Executor artifactIo,
            NavigationArtifactStore store, IndexedSource source, StagedShardedPhysicalNavigation physical,
            NavigationPublicationMode mode, CapturedAcousticSections sections, PreparationTrace trace) {
        long started = System.nanoTime();
        return trace.await(Stage.NAVIGATION_COMPILE, Stage.NAVIGATION_PHYSICAL,
            () -> store.compileWitnesses(source, physical, worker, artifactIo, this::checkpoint, cleanupAdmission))
            .handle((prepared, failure) -> {
                long wall = System.nanoTime() - started;
                if (failure != null) {
                    var cause = failure instanceof CompletionException wrapped ? wrapped.getCause() : failure;
                    return failedNavigation(mode, cause, 0, wall);
                }
                long sealQueued = trace.now();
                navigation.submit(artifactIo, () -> compileNavigation(mode, sections, trace, Stage.NAVIGATION_SEAL, sealQueued,
                    () -> store.sealIndexed(source, physical, prepared, this::checkpoint), Stage.NAVIGATION_COMPILE));
                return navigation.result.thenApply(sealed -> release(prepared, sealed, 0, wall));
            }).thenCompose(compiled -> compiled);
    }

    private static CompletableFuture<Outcome<MapCompilationResult.NavigationProduct>> failedNavigation(
            NavigationPublicationMode mode, Throwable failure, long queueNanos, long wallNanos) {
        var optional = MapCompilationResult.optionalNavigationFailure(mode, failure);
        return CompletableFuture.completedFuture(new Outcome<>(optional, optional == null ? failure : null, queueNanos, wallNanos));
    }

    private Acoustics compileAcoustics(AcousticArtifactStore store, MapDefinition definition, AcousticBounds bounds,
            CapturedAcousticSections sections, PreparationTrace trace, long queuedAt) throws Exception {
        AcousticTopology topology;
        try (var span = trace.enter(Stage.ACOUSTIC_COMPILE, queuedAt, Stage.CAPTURE, Stage.CAPTURE_ENCODING)) {
            sections.traceReads(span);
            try {
                topology = store.compilePaged(definition, bounds, sections, this::checkpoint);
                span.complete(topology.pageCount(), 0);
            } finally {
                sections.stopTracingReads();
            }
        }
        try {
            return validate(definition, topology, trace, Stage.ACOUSTIC_COMPILE);
        } catch (Throwable failure) {
            var disposal = new net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal(java.util.List.of(topology));
            try { disposal.close(); }
            catch (IOException cleanup) {
                if (failure != cleanup) failure.addSuppressed(cleanup);
                disposal.retainAfterFailure(failure, cleanupAdmission);
            }
            throw failure;
        }
    }

    private MapCompilationResult.NavigationProduct compileNavigation(NavigationPublicationMode mode,
            CapturedAcousticSections sections, PreparationTrace trace, Stage stage, long queuedAt,
            MapCompilationResult.StagedNavigationCompiler compiler, Stage... dependencies) throws IOException {
        try (var span = trace.enter(stage, queuedAt, dependencies)) {
            sections.traceReads(span);
            try {
                var product = MapCompilationResult.compileStagedNavigation(mode, compiler);
                if (product.optionalFailure().isEmpty()) span.complete(product.present() ? 1 : 0,
                    product.staged().map(value -> value.encodedBytes()).orElse(0L));
                return product;
            } finally {
                sections.stopTracingReads();
            }
        }
    }

    private Outcome<MapCompilationResult.NavigationProduct> release(AutoCloseable resource,
            Outcome<MapCompilationResult.NavigationProduct> compiled, long queueNanos, long wallNanos) {
        var failure = compiled.failure();
        if (resource != null) {
            try {
                resource.close();
            } catch (Throwable cleanup) {
                if (failure == null) failure = cleanup;
                else if (failure != cleanup) failure.addSuppressed(cleanup);
                new net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal(java.util.List.of(resource))
                    .retainAfterFailure(failure, cleanupAdmission);
            }
        }
        return new Outcome<>(compiled.value(), failure, queueNanos + compiled.queueNanos(), wallNanos + compiled.wallNanos());
    }

    private Acoustics validate(MapDefinition definition, AcousticTopology topology, PreparationTrace trace, Stage dependency) {
        try (var span = trace.enter(Stage.ACOUSTIC_VALIDATION, trace.now(), dependency)) {
            checkpoint();
            var validation = new AcousticMapValidator().validate(definition, topology, this::checkpoint);
            if (!validation.valid()) return new Acoustics(topology, new MapCompilationException(validation.issues()));
            span.complete(1, 0);
            return new Acoustics(topology, null);
        }
    }

    private record Pair(Outcome<Acoustics> acoustic, Outcome<MapCompilationResult.NavigationProduct> navigation) {}

    private static Throwable compilationFailure(Pair pair) {
        var completed = EnumSet.noneOf(ValidationPass.class);
        var failure = pair.acoustic().failure();
        if (failure != null)
            return failure instanceof MapCompilationException rejected ? rejected.withCoverage(ValidationPass.TOPOLOGY, completed) : failure;

        completed.add(ValidationPass.TOPOLOGY);
        failure = pair.navigation().failure();
        if (failure != null)
            return failure instanceof MapCompilationException rejected ? rejected.withCoverage(ValidationPass.NAVIGATION, completed) : failure;

        if (pair.navigation().value().present()) completed.add(ValidationPass.NAVIGATION);
        var acoustics = pair.acoustic().value();
        var invalid = acoustics == null ? null : acoustics.invalid();
        return invalid == null ? null : invalid.withCoverage(ValidationPass.ACOUSTIC_VALIDATION, completed);
    }

    private void discard(Acoustics acoustics, MapCompilationResult.NavigationProduct navigation, Throwable failure) {
        var resources = new java.util.ArrayList<AutoCloseable>();
        if (acoustics != null) resources.add(acoustics.topology());
        if (navigation != null) navigation.staged().ifPresent(resources::add);
        var disposal = new net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal(resources);
        try {
            disposal.close();
        } catch (IOException cleanup) {
            if (failure != cleanup) failure.addSuppressed(cleanup);
            disposal.retainAfterFailure(failure, cleanupAdmission);
        }
    }

    CompletableFuture<AcousticCompilationJob.Compiled> result() { return result; }
    CompletableFuture<Void> finished() { return finished; }

    void cancel() {
        cancelled.set(true);
        if (acoustic != null) acoustic.cancelBeforeEntry();
        // Once indexed geometry is queued, its worker owns releasing the index and pin.
        if (navigationInput != null) navigationInput.cancelBeforeEntry();
        else navigation.cancelBeforeEntry();
    }

    private void checkpoint() {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new CancellationException("Map compilation cancelled");
    }

    private final class Task<T> {
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final CompletableFuture<Outcome<T>> result = new CompletableFuture<>();

        void submit(Executor executor, Callable<T> work) {
            long submitted = System.nanoTime();
            try {
                executor.execute(() -> {
                    if (!claimed.compareAndSet(false, true)) return;
                    long started = System.nanoTime();
                    T value = null;
                    Throwable failure = null;
                    try {
                        checkpoint();
                        value = work.call();
                    } catch (Throwable error) {
                        failure = error;
                    }
                    result.complete(new Outcome<>(value, failure, started - submitted, System.nanoTime() - started));
                });
            } catch (RuntimeException failure) {
                if (claimed.compareAndSet(false, true)) result.complete(new Outcome<>(null, failure, 0, 0));
            }
        }

        void cancelBeforeEntry() {
            if (claimed.compareAndSet(false, true))
                result.complete(new Outcome<>(null, new CancellationException("Map compilation cancelled before entry"), 0, 0));
        }
    }
}
