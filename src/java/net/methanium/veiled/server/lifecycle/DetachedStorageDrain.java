package net.methanium.veiled.server.lifecycle;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class DetachedStorageDrain {
    private static final ScheduledExecutorService CLEANUP = Executors.newScheduledThreadPool(2,
        Thread.ofPlatform().daemon().name("Veiled-Detached-Release-", 0).factory());
    private static final java.util.Set<RetryingRelease> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final String resource;
    private final CompletableFuture<Void> settled;
    private final CompletableFuture<Void> firstAttempt;
    private final Supplier<String> pendingReason;

    public DetachedStorageDrain(String resource, CompletableFuture<Void> settled) {
        this(resource, settled, () -> "Detached storage is still owned");
    }

    private DetachedStorageDrain(String resource, CompletableFuture<Void> settled, Supplier<String> pendingReason) {
        this(resource, settled, settled, pendingReason);
    }

    private DetachedStorageDrain(String resource, CompletableFuture<Void> settled, CompletableFuture<Void> firstAttempt,
            Supplier<String> pendingReason) {
        this.resource = Objects.requireNonNull(resource);
        this.settled = Objects.requireNonNull(settled);
        this.firstAttempt = firstAttempt;
        this.pendingReason = pendingReason;
    }

    public static DetachedStorageDrain releaseAfter(String resource, CompletableFuture<Void> dependencies,
            AutoCloseable owned) {
        Objects.requireNonNull(owned);
        var phase = new AtomicReference<>("Waiting for dependent work");
        var settled = dependencies.thenCompose(ignored -> {
            phase.set("Resource release is queued");
            return CompletableFuture.runAsync(() -> {
                try {
                    closeOwned(owned, phase);
                } catch (Exception failure) {
                    throw new CompletionException(failure);
                }
            }, CLEANUP);
        });
        return new DetachedStorageDrain(resource, settled, phase::get);
    }

    public static DetachedStorageDrain releaseAfterRetrying(String resource, CompletableFuture<Void> dependencies,
            AutoCloseable owned) {
        return releaseAfterRetrying(resource, dependencies, owned, CLEANUP::schedule);
    }

    static RetrySchedule cleanupSchedule() { return CLEANUP::schedule; }

    @FunctionalInterface
    interface RetrySchedule {
        void schedule(Runnable attempt, long delay, TimeUnit unit);
    }

    static DetachedStorageDrain releaseAfterRetrying(String resource, CompletableFuture<Void> dependencies,
            AutoCloseable owned, RetrySchedule schedule) {
        var release = new RetryingRelease(resource, owned, schedule);
        pending.add(release);
        dependencies.whenComplete((ignored, failure) -> {
            if (failure == null) release.queue(0);
            else release.fail(failure);
        });
        return new DetachedStorageDrain(resource, release.settled, release.firstAttempt, release.phase::get);
    }

    private static final class RetryingRelease {
        final String resource;
        final AutoCloseable owned;
        final RetrySchedule schedule;
        final CompletableFuture<Void> settled = new CompletableFuture<>();
        final CompletableFuture<Void> firstAttempt = new CompletableFuture<>();
        final AtomicReference<String> phase = new AtomicReference<>("Waiting for dependent work");
        boolean reported;

        RetryingRelease(String resource, AutoCloseable owned, RetrySchedule schedule) {
            this.resource = Objects.requireNonNull(resource);
            this.owned = Objects.requireNonNull(owned);
            this.schedule = Objects.requireNonNull(schedule);
        }

        void queue(long delay) {
            try {
                schedule.schedule(this::attempt, delay, TimeUnit.SECONDS);
            } catch (RejectedExecutionException failure) {
                fail(failure);
            }
        }

        void attempt() {
            try {
                closeOwned(owned, phase);
                pending.remove(this);
                settled.complete(null);
                firstAttempt.complete(null);
            } catch (Exception failure) {
                phase.set("Resource release will retry");
                firstAttempt.completeExceptionally(failure);
                if (!reported) {
                    reported = true;
                    System.getLogger(DetachedStorageDrain.class.getName()).log(System.Logger.Level.WARNING,
                        "Could not release " + resource, failure);
                }
                queue(1);
            } catch (Error failure) {
                fail(failure);
                throw failure;
            }
        }

        void fail(Throwable failure) {
            settled.completeExceptionally(failure);
            firstAttempt.completeExceptionally(failure);
        }
    }

    private static void closeOwned(AutoCloseable owned, AtomicReference<String> phase) throws Exception {
        phase.set("Resource release is running");
        owned.close();
    }

    public CompletableFuture<Void> settled() { return settled.copy(); }
    public CompletableFuture<Void> firstAttempt() { return firstAttempt.copy(); }

    public DrainOutcome current() {
        if (!settled.isDone()) return DrainOutcome.retained(resource, pendingReason.get());
        try {
            settled.join();
        } catch (RuntimeException failure) {
            return DrainOutcome.failed(resource, failure);
        }
        return DrainOutcome.settled(resource);
    }
}
