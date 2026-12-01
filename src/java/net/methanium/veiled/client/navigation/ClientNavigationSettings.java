package net.methanium.veiled.client.navigation;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class ClientNavigationSettings {
    private record Pending(long generation, WorldIoExecutor.CancellableSubmission<NavigationSettings> work) {}

    private final WorldIoExecutor worker;
    private final Callable<NavigationSettings> loader;
    private final Runnable checkThread;
    private final Consumer<Throwable> reportFailure;
    private volatile NavigationSettings accepted = NavigationSettings.defaults();
    private Pending pending;
    private long generation;
    private boolean reloadRequested;
    private boolean stopping;

    ClientNavigationSettings(WorldIoExecutor worker, Callable<NavigationSettings> loader,
            Runnable checkThread, Consumer<Throwable> reportFailure) {
        this.worker = worker;
        this.loader = loader;
        this.checkThread = checkThread;
        this.reportFailure = reportFailure;
    }

    NavigationSettings current() { return accepted; }

    void requestReload() {
        checkThread.run();
        if (stopping) return;
        generation++;
        reloadRequested = true;
    }

    void tick() {
        checkThread.run();
        if (stopping) return;
        if (pending != null && pending.work().workerFinished().isDone()) {
            var completed = pending;
            pending = null;
            if (completed.generation() == generation) {
                try {
                    accepted = completed.work().completion().join();
                } catch (CompletionException | CancellationException failure) {
                    reportFailure.accept(failure.getCause() == null ? failure : failure.getCause());
                }
            }
        }
        if (pending == null && reloadRequested) {
            reloadRequested = false;
            pending = new Pending(generation, worker.submitCancellable(
                () -> Objects.requireNonNull(loader.call()), () -> {}, ignored -> {}));
        }
    }

    void stop() {
        checkThread.run();
        stopping = true;
        if (pending != null) {
            pending.work().cancel();
            pending = null;
        }
    }
}
