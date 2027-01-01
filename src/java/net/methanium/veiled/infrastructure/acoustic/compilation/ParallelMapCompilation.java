package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.methanium.veiled.debug.performance.PublicationReport;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.WalkGraphCompiler;
import net.methanium.veiled.infrastructure.navigation.direction.WalkGraph;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Stage;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.map.authoring.diagnostic.ValidationPass;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.MapCompilationException;

final class ParallelMapCompilation {
    private record Outcome<T>(T value, Throwable failure, long queueNanos, long wallNanos) {}
    private record Acoustics(AcousticTopology topology, MapCompilationException invalid) {}

    private final Consumer<AutoCloseable> cleanupAdmission;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final Task<Acoustics> acoustic;
    private final Task<MapCompilationResult.NavigationProduct> navigation = new Task<>();
    private final CompletableFuture<AcousticCompilationJob.Compiled> result = new CompletableFuture<>();
    private final CompletableFuture<Void> finished;

    /** @param retainedAcoustics opens the rooms of an earlier publication, or null to compile them */
    ParallelMapCompilation(Executor worker, AcousticArtifactStore acousticStore, Callable<AcousticTopology> retainedAcoustics,
            NavigationArtifactStore navigationStore, MapDefinition definition, AcousticBounds bounds, CapturedAcousticSections sections,
            AcousticCaptureSpool spool, NavigationPublicationMode mode, PreparationTrace trace, long captureWall, long copied, long reused,
            PartitionWindow partitions, NavigationCompileSource source, Consumer<AutoCloseable> cleanupAdmission) {
        this.cleanupAdmission = cleanupAdmission;
        long queuedAt = trace.now();
        boolean buildsAcoustics = retainedAcoustics == null;
        boolean buildsNavigation = mode != NavigationPublicationMode.DISABLED;
        acoustic = buildsAcoustics && partitions == null ? new Task<>() : null;
        trace.beginCompilation((buildsAcoustics ? 1 + (partitions == null ? 0 : sections.sectionCount()) : 0) + (buildsNavigation ? 2 : 0));
        var acousticResult = acoustic == null ? new CompletableFuture<Outcome<Acoustics>>() : acoustic.result;
        var acousticsDone = acousticResult.thenApply(outcome -> {
            if (buildsAcoustics && outcome.failure() == null) trace.compiled(1);
            return outcome;
        });

        int slots = partitions == null ? 1 : partitions.slots();
        // Walkable spots only need the blocks. The search for directions also needs to know the house rooms.
        long walkStarted = System.nanoTime();
        var walk = !buildsNavigation ? CompletableFuture.completedFuture(new Outcome<WalkGraph>(null, null, 0, 0))
            : trace.await(Stage.NAVIGATION_PHYSICAL, Stage.CAPTURE, () -> WalkGraphCompiler.compile(new CapturedMapGeometry(definition, sections),
                worker, slots, this::checkpoint)).handle((graph, failure) -> {
                    if (failure == null) trace.compiled(1);
                    return new Outcome<>(graph, unwrap(failure), 0, System.nanoTime() - walkStarted);
                });
        var navigationDone = walk.thenCombine(acousticsDone, (graph, rooms) -> {
            if (!buildsNavigation) return CompletableFuture.completedFuture(new Outcome<>(MapCompilationResult.NavigationProduct.absent(), null, 0, 0));
            if (graph.failure() != null) return failedNavigation(mode, graph);
            if (rooms.failure() != null)
                return CompletableFuture.completedFuture(new Outcome<MapCompilationResult.NavigationProduct>(null, rooms.failure(), 0, graph.wallNanos()));
            long sealQueued = trace.now();
            navigation.submit(worker, () -> {
                try (var span = trace.enter(Stage.NAVIGATION_SEAL, sealQueued, Stage.NAVIGATION_PHYSICAL, Stage.ACOUSTIC_COMPILE)) {
                    var topology = buildsAcoustics ? rooms.value().topology() : retainedAcoustics.call();
                    try {
                        var product = MapCompilationResult.compileNavigation(mode,
                            () -> navigationStore.seal(definition, graph.value(), source, topology::roomOnWorker,
                                worker, slots, this::checkpoint));
                        if (product.optionalFailure().isEmpty()) span.complete(1, product.staged().orElseThrow().encodedBytes());
                        return product;
                    } finally {
                        if (!buildsAcoustics) topology.close();
                    }
                }
            });
            return navigation.result.thenApply(sealed -> {
                if (sealed.failure() == null) trace.compiled(1);
                return new Outcome<>(sealed.value(), sealed.failure(), sealed.queueNanos(), graph.wallNanos() + sealed.wallNanos());
            });
        }).thenCompose(compiled -> compiled);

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
                        pair.navigation().wallNanos(), copied, reused, 0, navigationOutput.optionalFailure().orElse(null), 0, false);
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
                    long queueNanos = trace.acousticPartitions().initialQueueNanos();
                    acousticResult.complete(new Outcome<>(output, unwrap(failure), queueNanos, trace.now() - queuedAt - queueNanos));
                });
            } catch (RuntimeException failure) {
                acousticResult.complete(new Outcome<>(null, failure, 0, trace.now() - queuedAt));
            }
        } else {
            acousticResult.complete(new Outcome<>(null, null, 0, 0));
        }
    }

    private static Throwable unwrap(Throwable failure) {
        return failure instanceof CompletionException wrapped && wrapped.getCause() != null ? wrapped.getCause() : failure;
    }

    private static CompletableFuture<Outcome<MapCompilationResult.NavigationProduct>> failedNavigation(
            NavigationPublicationMode mode, Outcome<?> outcome) {
        var optional = MapCompilationResult.optionalNavigationFailure(mode, outcome.failure());
        return CompletableFuture.completedFuture(new Outcome<>(optional, optional == null ? outcome.failure() : null,
            outcome.queueNanos(), outcome.wallNanos()));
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
        var resources = new ArrayList<AutoCloseable>();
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
        navigation.cancelBeforeEntry();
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
