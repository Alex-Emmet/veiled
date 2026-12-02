package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticDistanceField;
import net.methanium.veiled.server.spatial.VoiceContributionSink.Permission;
import net.methanium.veiled.spatial.SpatialContextId;

final class AcousticPairPublisher {
    private static final Duration MAX_SAMPLE_AGE = Duration.ofMillis(500);
    private static final long OUTPUT_BYTES = 16L * 1024 * 1024;

    record Dependencies(SpatialContextId context, long topology, long portals, Permission permission) {}
    record Projection(Dependencies dependencies, AcousticEndpointSample sample, AcousticVoiceSnapshot acoustics,
            AcousticPairProjection lineage) {
        Projection(Dependencies dependencies, AcousticEndpointSample sample, AcousticVoiceSnapshot acoustics) {
            this(dependencies, sample, acoustics, null);
        }
    }
    record Capture(AcousticPairProjection input, List<AcousticFieldRequest> requests) {
        Capture { requests = List.copyOf(requests); }
    }

    private final Executor worker;
    private final LongSupplier clock;
    private final long maxAgeNanos;
    private final long outputBytes;
    private Work pending;
    private Projection installed;
    private Capture capture;
    private Dependencies captureDependencies;
    private long capturedAt;
    private Map<AcousticFieldKey, IndexedAcousticDistanceField> projectedFields;
    private long ordinal;

    AcousticPairPublisher(Executor worker) {
        this(worker, System::nanoTime, MAX_SAMPLE_AGE, OUTPUT_BYTES);
    }

    AcousticPairPublisher(Executor worker, LongSupplier clock, Duration maxAge, long outputBytes) {
        this.worker = worker;
        this.clock = clock;
        this.maxAgeNanos = maxAge.toNanos();
        this.outputBytes = outputBytes;
        if (maxAgeNanos <= 0 || outputBytes <= 0) throw new IllegalArgumentException("Invalid acoustic projection limits");
    }

    boolean busy() { return pending != null; }

    boolean refreshDue(Dependencies current) {
        return installed == null || !installed.dependencies().equals(current)
            || clock.getAsLong() - installed.sample().capturedAtNanos() >= Math.max(1, maxAgeNanos / 2);
    }

    boolean hasFreshProjection(Dependencies current) {
        return installed != null && current.equals(installed.dependencies()) && installed.sample().freshAt(clock.getAsLong());
    }

    long captureTime() { return clock.getAsLong(); }

    boolean capturing() { return capture != null; }

    void capture(Capture next, Dependencies dependencies, long capturedAtNanos) {
        capture = next;
        captureDependencies = dependencies;
        capturedAt = capturedAtNanos;
        projectedFields = null;
    }

    void discardCapture() {
        capture = null;
        captureDependencies = null;
        projectedFields = null;
    }

    // Keep one endpoint sample through field lookup so motion cannot invalidate each pending source.
    void advance(Dependencies dependencies, AcousticFieldCache cache) {
        if (capture == null) return;
        var sample = new AcousticEndpointSample(ordinal + 1, capturedAt, maxAgeNanos);
        if (!dependencies.equals(captureDependencies) || !sample.freshAt(clock.getAsLong())) {
            discardCapture();
            return;
        }
        if (busy()) return;
        var fields = cache.plan(capture.requests(), dependencies.portals());
        if (fields.equals(projectedFields)) return;
        var input = capture.input().withFields(fields);
        if (!submit(dependencies, sample, input)) return;

        ordinal = sample.ordinal();
        projectedFields = fields;
        if (input.ready()) discardCapture();
    }

    private boolean submit(Dependencies dependencies, AcousticEndpointSample sample, AcousticPairProjection input) {
        var task = new Work(cancelled -> {
            if (!sample.freshAt(clock.getAsLong())) return null;
            var acoustics = input.project(outputBytes, () -> cancelled.getAsBoolean() || !sample.freshAt(clock.getAsLong()));
            return acoustics == null ? null : new Projection(dependencies, sample, acoustics, input);
        });
        try {
            worker.execute(task);
        } catch (RejectedExecutionException saturated) {
            return false;
        }
        pending = task;
        return true;
    }

    Projection adopt(Dependencies current) {
        if (pending == null || !pending.completion.isDone()) return null;
        var task = pending;
        pending = null;
        if (task.cancelled) return null;

        try {
            var result = task.completion.join();
            if (!canAdopt(result, installed, current, clock.getAsLong())) return null;
            installed = result;
            return result;
        } catch (CompletionException failed) {
            net.methanium.veiled.Veiled.LOGGER.warn("Acoustic pair projection failed", failed.getCause());
            return null;
        }
    }

    static boolean canAdopt(Projection result, Projection installed, Dependencies current, long now) {
        return result != null && current.equals(result.dependencies()) && result.sample().freshAt(now)
            && (installed == null || !current.equals(installed.dependencies())
                || result.sample().ordinal() > installed.sample().ordinal());
    }

    Projection restrict(Dependencies current,
            java.util.function.Predicate<IndexedAcousticDistanceField> valid) {
        var previous = installed;
        invalidate();
        if (previous == null || previous.lineage() == null || !previous.sample().freshAt(clock.getAsLong())
                || !previous.dependencies().context().equals(current.context())
                || !previous.dependencies().permission().equals(current.permission())) return null;
        var acoustics = previous.lineage().retain(previous.acoustics(), valid);
        installed = new Projection(current, previous.sample(), acoustics, previous.lineage());
        return installed;
    }

    void invalidate() {
        installed = null;
        discardCapture();
        if (pending == null) return;
        pending.cancel();
        if (worker instanceof ThreadPoolExecutor pool) pool.remove(pending);
    }

    CompletableFuture<Void> workersFinished() {
        return pending == null ? CompletableFuture.completedFuture(null) : pending.completion.handle((result, failure) -> null);
    }

    private static final class Work implements Runnable {
        private final AtomicReference<Function<BooleanSupplier, Projection>> queued;
        private final CompletableFuture<Projection> completion = new CompletableFuture<>();
        private volatile boolean cancelled;

        Work(Function<BooleanSupplier, Projection> project) {
            queued = new AtomicReference<>(project);
        }

        void cancel() {
            cancelled = true;
            if (queued.getAndSet(null) != null) completion.complete(null);
        }

        @Override public void run() {
            var project = queued.getAndSet(null);
            if (project == null) return;

            try {
                completion.complete(project.apply(() -> cancelled));
            } catch (RuntimeException | Error failure) {
                completion.completeExceptionally(failure);
            }
        }
    }
}
