package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.debug.performance.*;

public final class AcousticFieldScheduler {
    private static final int MAX_UNSETTLED_JOBS = 64;
    private final Executor worker;
    private final Map<AcousticFieldKey, PendingJob> pending = new HashMap<>();
    private final Set<CompletableFuture<Void>> workers = new HashSet<>();
    private final Consumer<AcousticFieldResult> completed;
    private final Consumer<Throwable> failed;
    private final Function<AcousticFieldRequest, IndexedAcousticDistanceField> search;
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    private boolean released;

    private record Outcome(AcousticFieldResult result, Throwable failure) {}

    private static final class PendingJob {
        Work task;
        private boolean closed;
        private Outcome outcome;

        synchronized void offer(Outcome result) {
            if (!closed) outcome = result;
        }

        synchronized Outcome take() {
            var result = outcome;
            if (result != null) close();
            return result;
        }

        synchronized void close() {
            closed = true;
            outcome = null;
        }

        synchronized long completionBytes() {
            return outcome == null || outcome.result() == null ? 0 : outcome.result().field().estimatedBytes();
        }
    }

    private static final class Work implements Runnable {
        private final FutureTask<Void> task;
        private final java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
        final CompletableFuture<Void> finished = new CompletableFuture<>();

        Work(Callable<Void> operation) { task = new FutureTask<>(operation); }

        void interrupt() { task.cancel(true); }

        void finishIfQueued() {
            if (claimed.compareAndSet(false, true)) finished.complete(null);
        }

        @Override public void run() {
            if (!claimed.compareAndSet(false, true)) return;
            try {
                task.run();
            } finally {
                finished.complete(null);
            }
        }
    }

    public AcousticFieldScheduler(Executor worker, Consumer<AcousticFieldResult> completed, Consumer<Throwable> failed) {
        this(worker, completed, failed, new IndexedAcousticPathfinder()::searchOnWorker);
    }

    AcousticFieldScheduler(Executor worker, Consumer<AcousticFieldResult> completed, Consumer<Throwable> failed,
            Function<AcousticFieldRequest, IndexedAcousticDistanceField> search) {
        this.worker = worker;
        this.completed = completed;
        this.failed = failed;
        this.search = search;
    }

    public int pendingCount() { return pending.size(); }

    public long completionBytes() {
        return pending.values().stream().mapToLong(PendingJob::completionBytes).sum();
    }

    public CompletableFuture<Void> workersFinished() {
        workers.removeIf(CompletableFuture::isDone);
        return CompletableFuture.allOf(workers.toArray(CompletableFuture[]::new));
    }

    private void reportPending() {
        PerformanceRegistry.shared.gauge(PerformanceGauge.ACOUSTIC_FIELDS_PENDING, metricOwner, pending.size());
    }

    public boolean request(AcousticFieldRequest request) {
        if (released) return false;
        if (pending.containsKey(request.key())) return true;
        workers.removeIf(CompletableFuture::isDone);
        if (pending.size() >= MAX_UNSETTLED_JOBS || workers.size() >= MAX_UNSETTLED_JOBS) return false;

        var key = request.key();
        var job = new PendingJob();
        long submitted = System.nanoTime();
        var task = new Work(() -> {
            Outcome outcome;
            try {
                PerformanceRegistry.shared.recordQueueWait(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH, System.nanoTime() - submitted);
                outcome = new Outcome(new AcousticFieldResult(key, search.apply(request)), null);
            } catch (AcousticPagesPending pendingPages) {
                outcome = new Outcome(null, null);
            } catch (RuntimeException | Error failure) {
                outcome = new Outcome(null, failure);
            }
            PerformanceRegistry.shared.recordWall(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH, System.nanoTime() - submitted);
            job.offer(outcome);
            return null;
        });
        job.task = task;
        workers.add(task.finished);
        pending.put(key, job);
        reportPending();
        try {
            worker.execute(task);
            return true;
        } catch (RejectedExecutionException failure) {
            pending.remove(key, job);
            cancel(job);
            reportPending();
            PerformanceRegistry.shared.add(PerformanceCounter.ACOUSTIC_WORKER_REJECTIONS, 1);
            failed.accept(failure);
            return false;
        }
    }

    public void drainCompleted() {
        var jobs = pending.values().iterator();
        while (jobs.hasNext()) {
            var outcome = jobs.next().take();
            if (outcome == null) continue;

            jobs.remove();
            if (outcome.result() != null) completed.accept(outcome.result());
            else if (outcome.failure() != null) failed.accept(outcome.failure());
        }
        reportPending();
    }

    public void retainOnly(Set<AcousticFieldKey> wanted) {
        var iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (wanted.contains(entry.getKey())) continue;
            var job = entry.getValue();
            iterator.remove();
            cancel(job);
        }
        reportPending();
    }

    private void cancel(PendingJob job) {
        job.close();
        var task = job.task;
        task.interrupt();
        if (worker instanceof ThreadPoolExecutor pool) pool.remove(task);
        task.finishIfQueued();
    }

    public void cancelPending() { retainOnly(Set.of()); }

    public void release() {
        released = true;
        cancelPending();
    }
}
