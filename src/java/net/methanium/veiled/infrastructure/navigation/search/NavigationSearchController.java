package net.methanium.veiled.infrastructure.navigation.search;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class NavigationSearchController {
    private final Executor worker;
    private final Executor owner;
    private Work task;
    private long generation;
    private boolean retiring;
    private final java.util.Set<Work> workers = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public java.util.concurrent.CompletableFuture<Void> retire() {
        retiring = true;
        cancel();
        return java.util.concurrent.CompletableFuture.allOf(workers.stream().map(work -> work.settled)
            .toArray(java.util.concurrent.CompletableFuture[]::new));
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
        cancelled.cancel(true);
        if (worker instanceof ThreadPoolExecutor pool) pool.remove(cancelled);
        cancelled.finishIfQueued();
    }

    public <T> void request(Callable<T> calculate, Consumer<T> completed, Consumer<Exception> failed) {
        request(calculate, completed, failed, () -> {});
    }

    public <T> void request(Callable<T> calculate, Consumer<T> completed, Consumer<Exception> failed, Runnable workerFinished) {
        if (retiring) throw new IllegalStateException("Navigation searches are retiring");
        cancel();
        long request = generation;
        var next = new Work(() -> {
            Runnable outcome;
            try {
                var result = calculate.call();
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
        }, workerFinished);
        task = next;
        workers.add(next);
        next.settled.whenComplete((ignored, failure) -> {
            if (failure == null) workers.remove(next);
        });
        try {
            worker.execute(next);
        } catch (RejectedExecutionException failure) {
            next.cancel(false);
            next.finishIfQueued();
            task = null;
            failed.accept(failure);
        }
    }

    private static final class Work extends FutureTask<Void> {
        private final AtomicBoolean startedOrFinished = new AtomicBoolean();
        private final Runnable workerFinished;
        private final java.util.concurrent.CompletableFuture<Void> settled = new java.util.concurrent.CompletableFuture<>();

        private void finish() {
            try {
                workerFinished.run();
                settled.complete(null);
            } catch (RuntimeException | Error failure) {
                settled.completeExceptionally(failure);
                throw failure;
            }
        }

        Work(Callable<Void> calculate, Runnable workerFinished) {
            super(calculate);
            this.workerFinished = workerFinished;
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
