package net.methanium.veiled.server.lifecycle;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseState;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseStatus;
import net.methanium.veiled.server.runtime.RetryPolicy;

final class PrimarySaveRelease {
    interface Adapter {
        String stage();
        Outcome tryRelease();
    }

    sealed interface Outcome permits Released, Retryable, Uncertain {}
    record Released() implements Outcome {}
    record Retryable(Throwable failure) implements Outcome {}
    record Uncertain(Throwable failure) implements Outcome {}

    private final Path path;
    private final Adapter adapter;
    private final DetachedStorageDrain.RetrySchedule schedule;
    private final CompletableFuture<Void> settled = new CompletableFuture<>();
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile CompletableFuture<Void> attempt = new CompletableFuture<>();
    private volatile ReleaseStatus status;
    private int attempts;

    PrimarySaveRelease(Path path, Adapter adapter, DetachedStorageDrain.RetrySchedule schedule) {
        this.path = path;
        this.adapter = adapter;
        this.schedule = schedule;
        update("dependent storage", ReleaseState.WAITING_FOR_DEPENDENCIES, null);
    }

    void start(CompletableFuture<Void> dependencies) {
        if (!started.compareAndSet(false, true)) return;
        dependencies.whenComplete((ignored, failure) -> {
            if (failure != null) {
                fail("dependent storage", failure, false);
            } else {
                update(adapter.stage(), ReleaseState.READY, null);
                queue(0);
            }
        });
    }

    ReleaseStatus status() { return status; }
    CompletableFuture<Void> attempt() { return attempt.copy(); }
    CompletableFuture<Void> settled() { return settled.copy(); }

    private void queue(long delayTicks) {
        try {
            schedule.schedule(this::tryRelease, delayTicks * 50, TimeUnit.MILLISECONDS);
        } catch (RuntimeException failure) {
            fail("schedule release", failure, false);
        }
    }

    private void tryRelease() {
        if (attempts > 0) attempt = new CompletableFuture<>();
        attempts++;
        String stage = adapter.stage();
        update(stage, ReleaseState.RUNNING, null);
        try {
            switch (adapter.tryRelease()) {
                case Released() -> {
                    update(adapter.stage(), ReleaseState.RELEASED, null);
                    attempt.complete(null);
                    settled.complete(null);
                }
                case Retryable(var failure) -> fail(adapter.stage(), failure, true);
                case Uncertain(var failure) -> fail(adapter.stage(), failure, false);
            }
        } catch (RuntimeException | LinkageError failure) {
            fail(stage, failure, false);
        }
    }

    private void fail(String stage, Throwable failure, boolean retryable) {
        update(stage, retryable ? ReleaseState.RETRYABLE_FAILURE : ReleaseState.BLOCKED, failure);
        attempt.completeExceptionally(failure);
        if (!retryable || RetryPolicy.shouldLog(attempts, 0, 0)) {
            Veiled.LOGGER.warn("Primary save release for {} stalled at {}", path, stage, failure);
        }
        if (retryable) queue(RetryPolicy.ancillaryDelay(attempts - 1));
    }

    private void update(String stage, ReleaseState state, Throwable failure) {
        status = new ReleaseStatus(path.toString(), stage, state, attempts, System.nanoTime(),
            failure == null ? null : failure.toString());
    }
}
