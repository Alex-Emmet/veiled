package net.methanium.veiled.client.navigation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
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
    private static final java.util.Set<CleanupReceipt> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static Ticket reserve() {
        return !stopping && tickets.tryAcquire() ? new Ticket() : null;
    }

    static void stopAdmission() { stopping = true; }

    static void drainAfter(CompletableFuture<Void> settled) {
        settled.thenRun(disposal::shutdown);
    }

    static final class CleanupReceipt {
        private final String resource;
        private final Function<Executor, CompletableFuture<Void>> cleanup;
        private final CompletableFuture<Void> settled = new CompletableFuture<>();
        private boolean started;

        CleanupReceipt(String resource, Function<Executor, CompletableFuture<Void>> cleanup) {
            this.resource = resource;
            this.cleanup = cleanup;
        }

        synchronized CompletableFuture<Void> start() {
            if (!started) {
                started = true;
                pending.add(this);
                attempt(true);
            }
            return settled.copy();
        }

        private void attempt(boolean first) {
            CompletableFuture<Void> attempt;
            try {
                attempt = cleanup.apply(disposal);
            } catch (RuntimeException failure) {
                attempt = CompletableFuture.failedFuture(failure);
            }
            attempt.whenComplete((ignored, failure) -> {
                if (failure == null) {
                    pending.remove(this);
                    settled.complete(null);
                } else {
                    if (first) Veiled.LOGGER.warn("{} cleanup will retry", resource, failure);
                    try {
                        disposal.schedule(() -> attempt(false), 1, TimeUnit.SECONDS);
                    } catch (RejectedExecutionException rejected) {
                        settled.completeExceptionally(rejected);
                    }
                }
            });
        }
    }

    static final class Receipts {
        private final java.util.Queue<CompletableFuture<Void>> receipts = new java.util.concurrent.ConcurrentLinkedQueue<>();

        void track(CompletableFuture<Void> receipt) {
            receipts.add(receipt);
            receipt.thenRun(() -> receipts.remove(receipt));
        }

        CompletableFuture<Void> settled() { return CompletableFuture.allOf(receipts.toArray(CompletableFuture[]::new)); }
    }

    static final class Ticket {
        private boolean activated;

        void releaseUnused() {
            if (activated) throw new IllegalStateException("Navigation retirement already started");
            activated = true;
            tickets.release();
        }

        CompletableFuture<Void> retire(long request, Function<Executor, CompletableFuture<Void>> cleanup, Runnable releaseCharge) {
            if (activated) throw new IllegalStateException("Navigation retirement already started");
            activated = true;
            return new CleanupReceipt("Navigation request " + request, cleanup).start()
                .thenRun(() -> {
                    releaseCharge.run();
                    tickets.release();
                });
        }
    }
}
