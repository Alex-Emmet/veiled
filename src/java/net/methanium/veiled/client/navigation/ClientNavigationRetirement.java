package net.methanium.veiled.client.navigation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.methanium.veiled.Veiled;

final class ClientNavigationRetirement {
    private static final Semaphore tickets = new Semaphore(16);
    private static final ScheduledThreadPoolExecutor disposal = new ScheduledThreadPoolExecutor(1, task -> {
        var thread = new Thread(task, "Veiled-Navigation-Disposal");
        thread.setDaemon(true);
        return thread;
    });
    private static boolean stopping;

    static Ticket reserve() {
        return !stopping && tickets.tryAcquire() ? new Ticket() : null;
    }

    static void stopAdmission() { stopping = true; }

    static void drainAfter(CompletableFuture<Void> settled) {
        settled.whenComplete((ignored, failure) -> disposal.shutdown());
    }

    static final class Ticket {
        private final CompletableFuture<Void> settled = new CompletableFuture<>();
        private boolean activated;

        void releaseUnused() {
            if (activated) throw new IllegalStateException("Navigation retirement already started");
            activated = true;
            tickets.release();
            settled.complete(null);
        }

        CompletableFuture<Void> retire(long request, Function<Executor, CompletableFuture<Void>> cleanup, Runnable releaseCharge) {
            if (activated) throw new IllegalStateException("Navigation retirement already started");
            activated = true;
            attempt(request, cleanup, releaseCharge, true);
            return settled.copy();
        }

        private void attempt(long request, Function<Executor, CompletableFuture<Void>> cleanup,
                Runnable releaseCharge, boolean first) {
            cleanup.apply(disposal).whenComplete((ignored, failure) -> {
                if (failure == null) {
                    releaseCharge.run();
                    tickets.release();
                    settled.complete(null);
                } else {
                    if (first) Veiled.LOGGER.warn("Navigation request {} cleanup will retry", request, failure);
                    disposal.schedule(() -> attempt(request, cleanup, releaseCharge, false), 1, TimeUnit.SECONDS);
                }
            });
        }
    }
}
