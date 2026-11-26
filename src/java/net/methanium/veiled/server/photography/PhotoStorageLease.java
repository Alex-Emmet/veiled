package net.methanium.veiled.server.photography;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.SequencedSet;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.session.state.GameSession;

/** A match's storage remains leased until the actual worker operation exits. */
public final class PhotoStorageLease implements PhotographRepository {
    private static final int MAX_OUTSTANDING = 18;
    private static final int OPTIONAL_OPERATIONS_PER_TICK = 8;
    private static final long OPTIONAL_NANOS_PER_TICK = 2_000_000L;
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(16), task -> {
            Thread thread = new Thread(task, "veiled-photo-io");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    private final PhotographStore store;
    private final LongSupplier clock;
    private final Executor executor;
    private int active;
    private int outstanding;
    private boolean closing;
    private boolean cleanupNext;
    private record Completion(long queuedNanos, Runnable apply) {}
    private final ArrayDeque<Completion> uploads = new ArrayDeque<>();
    private final ArrayDeque<Completion> optional = new ArrayDeque<>();
    private static final java.util.concurrent.atomic.AtomicLong HOOK_FAILURES = new java.util.concurrent.atomic.AtomicLong();
    private final SequencedSet<UUID> pendingDeletes = new LinkedHashSet<>();

    public PhotoStorageLease(PhotographStore store) { this(store, System::nanoTime, WORKERS); }

    PhotoStorageLease(PhotographStore store, LongSupplier clock, Executor executor) {
        this.store = store;
        this.clock = clock;
        this.executor = executor;
    }

    @FunctionalInterface private interface Operation<T> { T run() throws IOException; }

    private synchronized <T> void submit(PerformanceStage stage, Operation<T> operation,
            BiConsumer<T, Throwable> apply) {
        if (closing || outstanding >= MAX_OUTSTANDING) throw new RejectedExecutionException("Photo storage is busy or closing");
        active++;
        outstanding++;
        long queued = System.nanoTime(), unixMillis = System.currentTimeMillis();
        var trace = net.methanium.veiled.telemetry.TraceLink.root();
        UUID operationId = UUID.randomUUID();
        try {
            executor.execute(() -> {
                long started = System.nanoTime();
                try { PerformanceRegistry.shared.recordQueueWait(stage, started - queued); }
                catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
                T value = null;
                Throwable failure = null;
                try { value = operation.run(); }
                catch (IOException | RuntimeException | LinkageError exception) { failure = exception; }
                catch (Error fatal) { failure = fatal; }
                finally {
                    try {
                        PerformanceRegistry.shared.record(stage, System.nanoTime() - started);
                        PerformanceRegistry.shared.recordWall(stage, System.nanoTime() - queued);
                    } catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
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
                finally {
                    var completedValue = value;
                    var completedFailure = failure;
                    complete(stage == PerformanceStage.PHOTO_WRITE ? uploads : optional,
                        () -> apply.accept(completedValue, completedFailure));
                }
                if (failure instanceof Error fatal && !(fatal instanceof LinkageError)) throw fatal;
            });
        } catch (RuntimeException failure) {
            active--;
            outstanding--;
            throw failure;
        }
    }

    public void write(UUID photoId, UUID photographer, byte[] image, FilmState.Type type,
            BiConsumer<StoredPhoto, Throwable> apply) {
        if (image.length == 0 || image.length > PhotographStore.MAX_COMPRESSED_BYTES)
            throw new IllegalArgumentException("Photograph upload size is invalid");
        byte[] bytes = image.clone();
        submit(PerformanceStage.PHOTO_WRITE, () -> store.persist(photoId, photographer, bytes, type), apply);
    }

    public void readAsync(UUID photoId, String contentHash, BiConsumer<byte[], Throwable> apply) {
        submit(PerformanceStage.PHOTO_READ, () -> store.read(photoId, contentHash), apply);
    }

    public static void drainCompletions(GameSession session) {
        if (session != null && session.photography().repository() instanceof PhotoStorageLease lease) {
            lease.drain(session.photography()::pollDiscardedPhoto);
        }
    }

    public synchronized void discard(UUID photoId) {
        if (!closing) pendingDeletes.add(photoId);
    }

    private synchronized void complete(ArrayDeque<Completion> mailbox, Runnable completion) {
        active--;
        if (closing) outstanding--;
        else mailbox.addLast(new Completion(clock.getAsLong(), completion));
    }

    void drain(Supplier<UUID> discardedPhoto) {
        int readyUploads;
        int readyOptional;
        synchronized (this) {
            if (closing) return;
            readyUploads = uploads.size();
            readyOptional = optional.size();
        }

        // Ready uploads settle before the next exposure expiry check.
        while (readyUploads > 0 && apply(uploads)) readyUploads--;

        long started = clock.getAsLong();
        var budget = new ResolutionWorkBudget(OPTIONAL_OPERATIONS_PER_TICK,
            () -> clock.getAsLong() - started < OPTIONAL_NANOS_PER_TICK);
        boolean cleanupAvailable = true;
        while (budget.trySpend()) {
            if (cleanupAvailable && (cleanupNext || readyOptional == 0)) {
                cleanupAvailable = submitDelete(discardedPhoto);
                if (cleanupAvailable) cleanupNext = false;
                continue;
            }
            if (readyOptional == 0 || !apply(optional)) break;
            readyOptional--;
            cleanupNext = true;
        }
    }

    private synchronized boolean submitDelete(Supplier<UUID> discardedPhoto) {
        if (closing) return false;
        UUID photoId = pendingDeletes.isEmpty() ? discardedPhoto.get() : pendingDeletes.removeFirst();
        if (photoId == null) return false;
        try {
            submit(PerformanceStage.PHOTO_DELETE, () -> { store.delete(photoId); return null; },
                (ignored, failure) -> { if (failure != null) discard(photoId); });
            return true;
        } catch (RejectedExecutionException busy) {
            pendingDeletes.addFirst(photoId);
            return false;
        }
    }

    private boolean apply(ArrayDeque<Completion> mailbox) {
        Completion completion;
        synchronized (this) {
            completion = mailbox.pollFirst();
            if (completion == null) return false;
            outstanding--;
        }
        long started = clock.getAsLong();
        try { PerformanceRegistry.shared.recordQueueWait(PerformanceStage.PHOTO_COMPLETION, started - completion.queuedNanos()); }
        catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
        try { completion.apply().run(); }
        finally {
            try { PerformanceRegistry.shared.record(PerformanceStage.PHOTO_COMPLETION, clock.getAsLong() - started); }
            catch (RuntimeException | LinkageError ignored) { HOOK_FAILURES.incrementAndGet(); }
        }
        return true;
    }

    @Override public synchronized void detach() {
        closing = true;
        outstanding -= uploads.size() + optional.size();
        uploads.clear();
        optional.clear();
        pendingDeletes.clear();
    }

    @Override public StoredPhoto persist(UUID photoId, byte[] image, FilmState.Type type) throws IOException {
        return store.persist(photoId, image, type);
    }
    @Override public StoredPhoto persist(UUID photoId, UUID photographer, byte[] image, FilmState.Type type)
            throws IOException {
        return store.persist(photoId, photographer, image, type);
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
