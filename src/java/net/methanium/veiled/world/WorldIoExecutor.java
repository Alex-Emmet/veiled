package net.methanium.veiled.world;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

public final class WorldIoExecutor implements AutoCloseable {
    private final ExecutorService executor;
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
    private final java.util.Set<Work<?>> pending = new java.util.HashSet<>();
    private boolean accepting = true;

    public synchronized <T> CompletableFuture<T> supply(Callable<T> operation) {
        return submit(operation).completion();
    }

    /** Rejection is evidence of non-admission, unlike an exceptional worker completion. */
    public record Submission<T>(boolean admitted, CompletableFuture<T> completion, CompletableFuture<Void> workerFinished) {}

    public synchronized <T> Submission<T> submit(Callable<T> operation) {
        if (!accepting) return new Submission<>(false, CompletableFuture.failedFuture(new java.util.concurrent.RejectedExecutionException("World I/O is draining")), CompletableFuture.completedFuture(null));
        var work = new Work<>(operation);
        pending.add(work);
        try { executor.execute(work); }
        catch (java.util.concurrent.RejectedExecutionException failure) {
            pending.remove(work);
            work.result.completeExceptionally(failure);
            work.finished.complete(null);
            return new Submission<>(false, work.result, work.finished);
        }
        return new Submission<>(true, work.result, work.finished);
    }

    private final class Work<T> implements Runnable {
        private final Callable<T> operation;
        private final CompletableFuture<T> result = new CompletableFuture<>();
        private final CompletableFuture<Void> finished = new CompletableFuture<>();
        Work(Callable<T> operation) { this.operation = operation; }
        @Override public void run() {
            try { result.complete(operation.call()); }
            catch (Throwable failure) { result.completeExceptionally(failure); }
            finally {
                finished.complete(null);
                synchronized (WorldIoExecutor.this) { pending.remove(this); }
            }
        }
    }

    public <T> CompletableFuture<T> supplyTimed(net.methanium.veiled.debug.performance.PerformanceStage stage,
            Callable<T> operation) {
        long submitted = System.nanoTime();
        var future = supply(() -> {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - submitted);
            return net.methanium.veiled.debug.performance.PerformanceTimer.measure(stage, operation);
        });
        future.whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared
            .recordWall(stage, System.nanoTime() - submitted));
        return future;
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

    /** Emergency shutdown settles queued futures too, rather than leaving callers waiting forever. */
    public synchronized void terminate() {
        accepting = false;
        var queued = executor.shutdownNow();
        var failure = new java.util.concurrent.CancellationException("World I/O terminated");
        for (var work : java.util.List.copyOf(pending)) work.result.completeExceptionally(failure);
        for (var task : queued) {
            var work = (Work<?>) task;
            work.finished.complete(null);
            pending.remove(work);
        }
    }

    @Override public void close() { drain(); }

    @FunctionalInterface public interface ThrowingRunnable { void run() throws Exception; }
}
