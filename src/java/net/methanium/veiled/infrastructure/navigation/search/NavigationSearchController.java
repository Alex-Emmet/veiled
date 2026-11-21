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

        Work(Callable<Void> calculate, Runnable workerFinished) {
            super(calculate);
            this.workerFinished = workerFinished;
        }

        void finishIfQueued() {
            if (startedOrFinished.compareAndSet(false, true)) workerFinished.run();
        }

        @Override
        public void run() {
            if (!startedOrFinished.compareAndSet(false, true)) return;
            try {
                super.run();
            } finally {
                workerFinished.run();
            }
        }
    }
}
