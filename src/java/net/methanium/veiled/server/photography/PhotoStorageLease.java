package net.methanium.veiled.server.photography;

import net.methanium.veiled.game.session.state.*;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;

/** A match's storage remains leased until the actual worker operation exits. */
public final class PhotoStorageLease implements PhotographRepository {
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(16), task -> {
            Thread thread = new Thread(task, "veiled-photo-io");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    private final PhotographStore store;
    private int active;
    private int outstanding;
    private boolean closing;
    private record Completion(long queuedNanos, Runnable apply) {}
    private final java.util.ArrayDeque<Completion> completions = new java.util.ArrayDeque<>();
    private static final java.util.concurrent.atomic.AtomicLong HOOK_FAILURES = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.Set<UUID> pendingDeletes = new java.util.HashSet<>();

    public PhotoStorageLease(PhotographStore store) { this.store = store; }

    @FunctionalInterface private interface Operation<T> { T run() throws IOException; }

    private synchronized <T> CompletableFuture<T> submit(PerformanceStage stage, Operation<T> operation) {
        if (closing || outstanding >= 18) throw new RejectedExecutionException("Photo storage is busy or closing");
        CompletableFuture<T> result = new CompletableFuture<>();
        active++;
        outstanding++;
        long queued = System.nanoTime(), unixMillis = System.currentTimeMillis();
        var trace = net.methanium.veiled.telemetry.TraceLink.root();
        UUID operationId = UUID.randomUUID();
        try {
            WORKERS.execute(() -> {
                long started = System.nanoTime();
                try { PerformanceRegistry.shared.recordQueueWait(stage, started - queued); }
                catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
                T value = null;
                Throwable failure = null;
                try { value = operation.run(); }
                catch (IOException | RuntimeException | LinkageError exception) { failure = exception; }
                catch (Error fatal) { result.completeExceptionally(fatal); throw fatal; }
                finally {
                    try {
                        PerformanceRegistry.shared.record(stage, System.nanoTime() - started);
                        PerformanceRegistry.shared.recordWall(stage, System.nanoTime() - queued);
                    } catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
                    synchronized (this) { active--; }
                }
                try {
                    long completed = System.nanoTime();
                    var context = java.util.Map.of("stage", stage.name(), "operation_id", operationId.toString());
                    net.methanium.veiled.telemetry.TelemetryHub.submit(new net.methanium.veiled.telemetry.TelemetryOperation(
                        operationId, unixMillis, "server.photography.operation", context,
                        new net.methanium.veiled.telemetry.TelemetryNumbers(java.util.Map.of(
                            "queue_wait_nanos", started - queued, "execution_nanos", completed - started,
                            "hook_failures", HOOK_FAILURES.get()), java.util.Map.of()), trace, completed - queued,
                        failure == null ? net.methanium.veiled.telemetry.OperationOutcome.COMPLETED
                            : net.methanium.veiled.telemetry.OperationOutcome.FAILED, java.util.List.of()));
                    if (failure != null)
                        net.methanium.veiled.telemetry.TelemetryHub.reportFailure("server.photography.failure",
                            net.methanium.veiled.telemetry.CaptureOrigin.HANDLED_FAILURE, context, failure, trace);
                } catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
                if (failure == null) result.complete(value);
                else result.completeExceptionally(failure);
            });
        } catch (RuntimeException failure) {
            active--;
            outstanding--;
            throw failure;
        }
        return result;
    }

    public CompletableFuture<StoredPhoto> write(UUID photoId, byte[] image, FilmState.Type type) {
        if (image.length == 0 || image.length > PhotographStore.MAX_COMPRESSED_BYTES)
            throw new IllegalArgumentException("Photograph upload size is invalid");
        byte[] bytes = image.clone();
        return submit(PerformanceStage.PHOTO_WRITE, () -> store.persist(photoId, bytes, type));
    }

    public CompletableFuture<byte[]> readAsync(UUID photoId) { return submit(PerformanceStage.PHOTO_READ, () -> store.read(photoId)); }

    public static void drainCompletions(net.methanium.veiled.game.session.state.GameSession session) {
        if (session != null && session.photography().repository() instanceof PhotoStorageLease lease) {
            session.photography().takeDiscardedPhotos().forEach(lease::discard);
            lease.drain();
        }
    }

    public void discard(UUID photoId) {
        pendingDeletes.add(photoId);
    }

    /** Completion delivery is drained by the server tick, not a fallible owner executor. */
    public synchronized void deliver(Runnable completion) {
        if (closing) outstanding--;
        else completions.addLast(new Completion(System.nanoTime(), completion));
    }

    public void drain() {
        while (true) {
            Completion completion;
            synchronized (this) {
                completion = completions.pollFirst();
                if (completion == null) break;
                outstanding--;
            }
            long started = System.nanoTime();
            try { PerformanceRegistry.shared.recordQueueWait(PerformanceStage.PHOTO_COMPLETION, started - completion.queuedNanos()); }
            catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
            try { completion.apply().run(); }
            finally {
                try { PerformanceRegistry.shared.record(PerformanceStage.PHOTO_COMPLETION, System.nanoTime() - started); }
                catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
            }
        }
        for (UUID photoId : java.util.Set.copyOf(pendingDeletes)) {
            try {
                submit(PerformanceStage.PHOTO_DELETE, () -> { store.delete(photoId); return null; }).whenComplete((ignored, failure) ->
                    deliver(() -> { if (failure != null) pendingDeletes.add(photoId); }));
                pendingDeletes.remove(photoId);
            } catch (RejectedExecutionException busy) {
                break;
            }
        }
    }

    @Override public synchronized void detach() {
        closing = true;
        outstanding -= completions.size();
        completions.clear();
        pendingDeletes.clear();
    }

    @Override public StoredPhoto persist(UUID photoId, byte[] image, FilmState.Type type) throws IOException {
        return store.persist(photoId, image, type);
    }
    @Override public byte[] read(UUID photoId) throws IOException { return store.read(photoId); }
    @Override public void deleteAll() throws IOException { store.deleteAll(); }
    @Override public synchronized boolean cleanupWhenIdle() throws IOException {
        detach();
        if (active != 0) return false;
        store.deleteAll();
        return true;
    }
}
