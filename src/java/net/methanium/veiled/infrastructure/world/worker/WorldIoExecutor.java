package net.methanium.veiled.infrastructure.world.worker;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;

public final class WorldIoExecutor implements AutoCloseable {
    private final java.util.concurrent.ThreadPoolExecutor executor;
    public WorldIoExecutor() { this("Veiled-World-IO", 64); }
    public WorldIoExecutor(String name, int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Queue capacity must be positive");
        executor = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(capacity), task -> {
                Thread thread = new Thread(task, name);
                thread.setDaemon(true);
                return thread;
            }, new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    }
    public WorldIoExecutor(java.util.concurrent.ThreadPoolExecutor executor) { this.executor = java.util.Objects.requireNonNull(executor); }

    private final java.util.Set<Work<?>> pending = new java.util.HashSet<>();
    private boolean accepting = true;

    public synchronized <T> CompletableFuture<T> supply(Callable<T> operation) {
        return submit(operation).completion();
    }

    /** Rejection is evidence of non-admission, unlike an exceptional worker completion. */
    public record Submission<T>(boolean admitted, CompletableFuture<T> completion, CompletableFuture<Void> workerFinished) {}

    public interface CancellableSubmission<T> extends AutoCloseable {
        boolean admitted();
        CompletableFuture<T> completion();
        CompletableFuture<Void> workerFinished();
        CompletableFuture<Void> cleanupFinished();
        void cancel();
        @Override default void close() { cancel(); }
    }

    public <T> Submission<T> submit(Callable<T> operation) {
        var work = enqueue(operation, null, null);
        return new Submission<>(work.admitted(), work.result, work.finished);
    }

    public <T> CancellableSubmission<T> submitCancellable(Callable<T> operation, Runnable cancelResources) {
        return enqueue(operation, java.util.Objects.requireNonNull(cancelResources), null);
    }

    public <T> CancellableSubmission<T> submitCancellable(Callable<T> operation, Runnable cancelResources,
            java.util.function.Consumer<T> discardResult) {
        return enqueue(operation, java.util.Objects.requireNonNull(cancelResources), java.util.Objects.requireNonNull(discardResult));
    }

    private <T> Work<T> enqueue(Callable<T> operation, Runnable cancelResources, java.util.function.Consumer<T> discardResult) {
        var work = new Work<>(operation, cancelResources, discardResult);
        RuntimeException rejection = null;
        synchronized (this) {
            if (!accepting) rejection = new java.util.concurrent.RejectedExecutionException("World I/O is draining");
            else {
                pending.add(work);
                try { executor.execute(work); work.admitted = true; }
                catch (java.util.concurrent.RejectedExecutionException failure) { pending.remove(work); rejection = failure; }
            }
        }
        if (rejection != null) {
            work.result.completeExceptionally(rejection);
            work.finish();
        }
        return work;
    }

    private final class Work<T> implements Runnable, CancellableSubmission<T> {
        private final Callable<T> operation;
        private final Runnable cancelResources;
        private final java.util.function.Consumer<T> discardResult;
        private final java.util.concurrent.atomic.AtomicInteger state = new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicBoolean cancellation = new java.util.concurrent.atomic.AtomicBoolean();
        private final CompletableFuture<T> result = new CompletableFuture<>();
        private final CompletableFuture<Void> finished = new CompletableFuture<>();
        private final CompletableFuture<Void> cleanup = new CompletableFuture<>();
        private Throwable discardFailure;
        private volatile boolean admitted;
        Work(Callable<T> operation, Runnable cancelResources, java.util.function.Consumer<T> discardResult) {
            this.operation = operation;
            this.cancelResources = cancelResources;
            this.discardResult = discardResult;
        }
        @Override public boolean admitted() { return admitted; }
        @Override public CompletableFuture<T> completion() { return result; }
        @Override public CompletableFuture<Void> workerFinished() { return finished; }
        @Override public CompletableFuture<Void> cleanupFinished() { return cleanup.copy(); }
        @Override public void cancel() {
            if (!admitted || finished.isDone() || !cancellation.compareAndSet(false, true)) return;
            boolean queued = state.compareAndSet(0, 2);
            try { if (cancelResources != null) cancelResources.run(); }
            catch (RuntimeException failure) {
                System.getLogger(WorldIoExecutor.class.getName()).log(System.Logger.Level.WARNING, "I/O cancellation resource cleanup failed", failure);
            } finally {
                result.cancel(false);
                if (queued && executor.remove(this)) finish();
            }
        }
        private void finish() {
            state.set(3);
            if (discardFailure == null) cleanup.complete(null);
            else cleanup.completeExceptionally(discardFailure);
            finished.complete(null);
            synchronized (WorldIoExecutor.this) { pending.remove(this); }
        }
        @Override public void run() {
            try {
                if (state.compareAndSet(0, 1)) {
                    var value = operation.call();
                    if (!result.complete(value) && discardResult != null) {
                        try { discardResult.accept(value); }
                        catch (Throwable failure) { discardFailure = failure; }
                    }
                }
            }
            catch (Throwable failure) { result.completeExceptionally(failure); }
            finally { finish(); }
        }
    }

    public <T> CompletableFuture<T> supplyTimed(net.methanium.veiled.debug.performance.PerformanceStage stage,
            Callable<T> operation) {
        return submitTimed(stage, operation).completion();
    }

    public <T> Submission<T> submitTimed(PerformanceStage stage,
            Callable<T> operation) {
        long submitted = System.nanoTime();
        var work = submit(timedOperation(stage, submitted, operation));
        work.completion().whenComplete((ignored, failure) -> PerformanceRegistry.shared
            .recordWall(stage, System.nanoTime() - submitted));
        return work;
    }

    public <T> CancellableSubmission<T> submitCancellableTimed(PerformanceStage stage, Callable<T> operation,
            Runnable cancelResources, Consumer<T> discardResult) {
        long submitted = System.nanoTime();
        var work = submitCancellable(timedOperation(stage, submitted, operation), cancelResources, discardResult);
        work.workerFinished().whenComplete((ignored, failure) -> PerformanceRegistry.shared
            .recordWall(stage, System.nanoTime() - submitted));
        return work;
    }

    private static <T> Callable<T> timedOperation(PerformanceStage stage, long submitted, Callable<T> operation) {
        return () -> {
            PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
            return PerformanceTimer.measure(stage, operation);
        };
    }

    public CompletableFuture<Void> runTimed(net.methanium.veiled.debug.performance.PerformanceStage stage, ThrowingRunnable operation) {
        return supplyTimed(stage, () -> { operation.run(); return null; });
    }

    public CompletableFuture<Void> run(ThrowingRunnable operation) {
        return supply(() -> { operation.run(); return null; });
    }

    public synchronized CompletableFuture<Void> drain() {
        accepting = false;
        executor.shutdown();
        return CompletableFuture.allOf(pending.stream().map(work -> work.finished).toArray(CompletableFuture[]::new));
    }

    synchronized CompletableFuture<Void> workersApartFrom(CancellableSubmission<?> detached) {
        return CompletableFuture.allOf(pending.stream().filter(work -> work != detached)
            .map(work -> work.finished).toArray(CompletableFuture[]::new));
    }

    /** Emergency shutdown settles queued futures too, rather than leaving callers waiting forever. */
    public CompletableFuture<Void> terminate() {
        java.util.List<Work<?>> owned;
        java.util.List<Runnable> queued;
        synchronized (this) {
            accepting = false;
            queued = executor.shutdownNow();
            owned = java.util.List.copyOf(pending);
        }
        for (var work : owned) {
            if (work.cancelResources != null) work.cancel();
            else work.result.completeExceptionally(new java.util.concurrent.CancellationException("World I/O terminated"));
        }
        for (var task : queued) if (task instanceof WorldIoExecutor.Work<?> work) work.finish();
        return CompletableFuture.allOf(owned.stream().map(work -> work.finished).toArray(CompletableFuture[]::new));
    }

    @Override public void close() { drain(); }

    @FunctionalInterface public interface ThrowingRunnable { void run() throws Exception; }
}
