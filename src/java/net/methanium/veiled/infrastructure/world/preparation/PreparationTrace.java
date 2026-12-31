package net.methanium.veiled.infrastructure.world.preparation;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.StartupOutcome;

public final class PreparationTrace {
    public enum Stage {
        ACCEPTED, CHUNK_LOAD, CAPTURE, CAPTURE_ENCODING, ACOUSTIC_COMPILE, NAVIGATION_COMPILE, ACOUSTIC_VALIDATION,
        ACOUSTIC_RECONCILIATION, NAVIGATION_PHYSICAL, NAVIGATION_SEAL,
        COMPILE_ADOPTION, MEDIA_VALIDATION, WORLD_PUBLICATION, MATCH_TEMPLATE, ACOUSTIC_PUBLICATION, NAVIGATION_PUBLICATION,
        RECEIPT_VERIFICATION, METADATA_COMMIT, OWNER_ADOPTION
    }

    public record Span(Stage stage, List<Stage> dependencies, long queuedAtNanos, long enteredAtNanos,
            long finishedAtNanos, long cpuNanos, long blockedNanos, long completedUnits, long encodedBytes, String worker,
            StartupOutcome outcome) {}

    private static final java.lang.management.ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final int MAX_SPANS = 64;
    private final UUID operation;
    private final long started = System.nanoTime();
    private final long unixMillis = System.currentTimeMillis();
    private final List<Span> spans = new ArrayList<>();
    private long omittedSpans;
    private record Capture(long ownerNanos, long inspected, long copied, long reused, long admittedBytesPerBatch) {}
    private Capture capture;
    private record Encoding(long queueNanos, long workerNanos) {}
    private Encoding encoding;
    private final PartitionWork acousticPartitions = new PartitionWork();
    private long compilationTotal;
    private long compilationCompleted;

    public PartitionWork acousticPartitions() { return acousticPartitions; }

    public record CompilationProgress(long completed, long total) {}

    public synchronized CompilationProgress compilationProgress() {
        return new CompilationProgress(compilationCompleted, compilationTotal);
    }

    public synchronized void beginCompilation(long total) { compilationTotal = total; }

    public synchronized void compiled(long units) {
        compilationCompleted = Math.min(compilationCompleted + units, compilationTotal);
    }

    public final class PartitionWork {
        private long admissionNanos;
        private long initialQueueNanos = -1;
        private long cpuQueuedNanos;
        private long cpuWallNanos;
        private long cpuNanos;
        private long ioQueuedNanos;
        private long ioWallNanos;
        private long encodedBytes;
        private long pendingBytes;
        private long peakPendingBytes;
        private long mergedPages;
        private int reservedSlots;

        public synchronized void admitted(long nanos, int slots) {
            admissionNanos = nanos;
            reservedSlots = slots;
        }

        public long threadCpuNanos() { return cpuTime(); }

        public synchronized void classified(long queued, long wall, long cpu, long bytes) {
            cpuQueuedNanos += queued;
            cpuWallNanos += wall;
            if (cpu >= 0 && cpuNanos >= 0) cpuNanos += cpu;
            else cpuNanos = -1;
            encodedBytes += bytes;
            pendingBytes += bytes;
            peakPendingBytes = Math.max(peakPendingBytes, pendingBytes);
        }

        public synchronized void ioEntered(long queued) {
            if (initialQueueNanos < 0) initialQueueNanos = admissionNanos + queued;
            ioQueuedNanos += queued;
        }

        public synchronized long initialQueueNanos() { return Math.max(0, initialQueueNanos); }

        public synchronized void ioRan(long wall) { ioWallNanos += wall; }

        public synchronized void merged(long bytes) {
            pendingBytes -= bytes;
            mergedPages++;
        }

        private synchronized String summary() {
            return reservedSlots == 0 ? "unadmitted" : "reservedSlots=" + reservedSlots + " admissionNanos=" + admissionNanos
                + " totalCpuQueuedNanos=" + cpuQueuedNanos + " totalCpuWallNanos=" + cpuWallNanos + " totalCpuNanos=" + cpuNanos
                + " totalIoQueuedNanos=" + ioQueuedNanos + " totalIoWallNanos=" + ioWallNanos + " encodedBytes=" + encodedBytes
                + " peakPendingBytes=" + peakPendingBytes + " mergedPages=" + mergedPages;
        }
    }

    public PreparationTrace(UUID operation) { this.operation = operation; }

    public UUID operation() { return operation; }

    public long now() { return System.nanoTime() - started; }

    public Work enter(Stage stage, long queuedAt, Stage... dependencies) {
        return new Work(stage, List.of(dependencies), queuedAt, true);
    }

    public Work enterAwait(Stage stage, long queuedAt, Stage... dependencies) {
        return new Work(stage, List.of(dependencies), queuedAt, false);
    }

    public <T> CompletableFuture<T> await(Stage stage, Stage dependency, Supplier<CompletableFuture<T>> submit) {
        long requested = now();
        var span = enterAwait(stage, requested, dependency);
        try {
            return submit.get().whenComplete((result, failure) -> {
                span.blocked(now() - requested);
                if (failure == null) span.complete(1, 0);
                span.close();
            });
        } catch (RuntimeException | Error failure) {
            span.close();
            throw failure;
        }
    }

    public final class Work implements AutoCloseable {
        private final Stage stage;
        private final List<Stage> dependencies;
        private final long queuedAt;
        private final long enteredAt = now();
        private final long startedCpu;
        private final String worker = Thread.currentThread().getName();
        private long blocked;
        private long units;
        private long bytes;
        private StartupOutcome outcome = StartupOutcome.FAILED;

        private Work(Stage stage, List<Stage> dependencies, long queuedAt, boolean measureCpu) {
            startedCpu = measureCpu ? cpuTime() : -1;
            this.stage = stage;
            this.dependencies = dependencies;
            this.queuedAt = queuedAt;
        }

        public void blocked(long nanos) { blocked += nanos; }

        public void complete(long completedUnits, long encodedBytes) {
            units = completedUnits;
            bytes = encodedBytes;
            outcome = StartupOutcome.COMPLETED;
        }

        @Override public void close() {
            long cpu = startedCpu < 0 ? -1 : Math.max(0, cpuTime() - startedCpu);
            retain(new Span(stage, dependencies, queuedAt, enteredAt, now(), cpu, blocked, units, bytes, worker, outcome));
        }
    }

    private static long cpuTime() {
        return THREADS.isCurrentThreadCpuTimeSupported() && THREADS.isThreadCpuTimeEnabled() ? THREADS.getCurrentThreadCpuTime() : -1;
    }

    private synchronized void retain(Span span) {
        if (spans.size() < MAX_SPANS) spans.add(span);
        else omittedSpans++;
    }

    public synchronized void capture(long queuedAt, long ownerNanos, long inspected, long copied, long reused, long admittedBytesPerBatch) {
        capture = new Capture(ownerNanos, inspected, copied, reused, admittedBytesPerBatch);
        retain(new Span(Stage.CAPTURE, List.of(Stage.CHUNK_LOAD), queuedAt, queuedAt, now(), -1, 0, inspected, 0,
            Thread.currentThread().getName(), StartupOutcome.COMPLETED));
    }

    public synchronized void encoding(long entered, long finished, long queueNanos, long workerNanos, long blockingWriteNanos,
            long sections, long bytes, String worker) {
        if (entered < 0) return;
        encoding = new Encoding(queueNanos, workerNanos);
        retain(new Span(Stage.CAPTURE_ENCODING, List.of(Stage.CHUNK_LOAD), entered - started, entered - started,
            finished - started, -1, blockingWriteNanos, sections, bytes, worker, StartupOutcome.COMPLETED));
    }

    public synchronized void finish(StartupOutcome outcome) {
        Veiled.LOGGER.info("Map preparation operation={} started={} wallNanos={} outcome={} capture={} encoding={} acousticPartitions=[{}] omittedSpans={} spans={}",
            operation, unixMillis, now(), outcome, capture, encoding, acousticPartitions.summary(), omittedSpans,
            List.copyOf(spans));
    }
}
