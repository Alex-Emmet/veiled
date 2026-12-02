package net.methanium.veiled.infrastructure.navigation.search;

import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

public final class NavigationSearchController {
    @FunctionalInterface
    public interface Calculation<T> {
        T call(Runnable checkpoint) throws Exception;
    }

    private final Executor worker;
    private final Executor owner;
    private Work task;
    private long generation;
    private boolean retiring;
    private final Set<Work> workers = ConcurrentHashMap.newKeySet();

    public CompletableFuture<Void> retire() {
        retiring = true;
        cancel();
        return CompletableFuture.allOf(workers.stream().map(work -> work.settled)
            .toArray(CompletableFuture[]::new));
    }

    public NavigationSearchController(Executor worker, Executor owner) {
        this.worker = worker;
        this.owner = owner;
    }

    public boolean searching() { return task != null; }

    public void cancel() {
        generation++;
        if (task == null) return;
        var cancelled = task;
        task = null;
        cancelled.cancellationStarted = System.nanoTime();
        cancelled.cancellation.request();
        cancelled.cancel(false);
        if (worker instanceof ThreadPoolExecutor pool) pool.remove(cancelled);
        cancelled.finishIfQueued();
    }

    public <T> void request(Callable<T> calculate, Consumer<T> completed, Consumer<Exception> failed) {
        request(calculate, completed, failed, () -> {});
    }

    public <T> void request(Callable<T> calculate, Consumer<T> completed, Consumer<Exception> failed, Runnable workerFinished) {
        request(checkpoint -> calculate.call(), completed, failed, workerFinished);
    }

    public <T> void request(Calculation<T> calculate, Consumer<T> completed, Consumer<Exception> failed) {
        request(calculate, completed, failed, () -> {});
    }

    public <T> void request(Calculation<T> calculate, Consumer<T> completed, Consumer<Exception> failed, Runnable workerFinished) {
        if (retiring) throw new IllegalStateException("Navigation searches are retiring");
        cancel();
        long request = generation;
        var cancellation = new IoCancellation();
        var next = new Work(() -> {
            Runnable outcome;
            try {
                cancellation.check();
                var result = calculate.call(cancellation::check);
                cancellation.check();
                outcome = () -> completed.accept(result);
            } catch (Exception failure) {
                outcome = () -> failed.accept(failure);
            }

            var publish = outcome;
            owner.execute(() -> {
                if (request != generation) return;
                task = null;
                publish.run();
            });
            return null;
        }, workerFinished, cancellation);
        task = next;
        workers.add(next);
        next.settled.whenComplete((ignored, failure) -> {
            if (failure == null) workers.remove(next);
        });
        try {
            worker.execute(next);
        } catch (RejectedExecutionException failure) {
            cancellation.request();
            next.cancel(false);
            next.finishIfQueued();
            task = null;
            failed.accept(failure);
        }
    }

    private static final class Work extends FutureTask<Void> {
        private final AtomicBoolean startedOrFinished = new AtomicBoolean();
        private final Runnable workerFinished;
        private final IoCancellation cancellation;
        private volatile long cancellationStarted;
        private final CompletableFuture<Void> settled = new CompletableFuture<>();

        private void finish() {
            try {
                workerFinished.run();
                long started = cancellationStarted;
                if (started != 0) PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_CANCEL_SETTLEMENT, System.nanoTime() - started);
                settled.complete(null);
            } catch (RuntimeException | Error failure) {
                settled.completeExceptionally(failure);
                throw failure;
            }
        }

        Work(Callable<Void> calculate, Runnable workerFinished, IoCancellation cancellation) {
            super(calculate);
            this.workerFinished = workerFinished;
            this.cancellation = cancellation;
        }

        void finishIfQueued() {
            if (startedOrFinished.compareAndSet(false, true)) finish();
        }

        @Override
        public void run() {
            if (!startedOrFinished.compareAndSet(false, true)) return;
            try {
                super.run();
            } finally {
                finish();
            }
        }
    }
}
