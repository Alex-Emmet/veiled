package net.methanium.veiled.navigation;

import java.util.concurrent.*;
import java.util.function.Consumer;

/** Owner-thread request state. Workers receive only the submitted detached calculation. */
public final class NavigationSearchController {
    private final Executor worker;
    private final Executor owner;
    private FutureTask<Void> task;
    private long generation;
    public NavigationSearchController(Executor worker, Executor owner) { this.worker = worker; this.owner = owner; }
    public boolean searching() { return task != null; }
    public void cancel() {
        generation++;
        if (task != null) {
            task.cancel(true);
            if (worker instanceof ThreadPoolExecutor pool) pool.remove(task);
            task = null;
        }
    }
    public void request(Callable<NavigationRoute> calculate, Consumer<NavigationRoute> completed, Consumer<Exception> failed) {
        cancel();
        long request = generation;
        task = new FutureTask<>(() -> {
            try {
                var result = calculate.call();
                owner.execute(() -> {
                    if (request != generation) return;
                    task = null; completed.accept(result);
                });
            } catch (Exception failure) {
                owner.execute(() -> {
                    if (request != generation) return;
                    task = null; failed.accept(failure);
                });
            }
            return null;
        });
        try { worker.execute(task); }
        catch (RejectedExecutionException failure) { task = null; failed.accept(failure); }
    }
}
