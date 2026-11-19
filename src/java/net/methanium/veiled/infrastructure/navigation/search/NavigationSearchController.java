package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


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
    public <T> void request(Callable<T> calculate, Consumer<T> completed, Consumer<Exception> failed) {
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
