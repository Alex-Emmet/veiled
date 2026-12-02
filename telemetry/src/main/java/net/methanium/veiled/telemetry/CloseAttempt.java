package net.methanium.veiled.telemetry;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CloseAttempt {
    private final ShutdownDeadline deadline;
    private final CompletableFuture<OwnerQuiescenceOutcome> quiescence = new CompletableFuture<>();
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private final AtomicBoolean claimed = new AtomicBoolean();
    private final AtomicBoolean draining = new AtomicBoolean();

    public CloseAttempt(ShutdownDeadline deadline) { this.deadline = java.util.Objects.requireNonNull(deadline); }
    public ShutdownDeadline deadline() { return deadline; }
    public CompletableFuture<Void> completion() { return completion.copy(); }

    public boolean tryBeginOwnerQuiescence() { return !deadline.expired() && claimed.compareAndSet(false, true); }

    public boolean completeOwnerQuiescence(OwnerQuiescenceOutcome outcome) {
        if (!claimed.get()) return false;
        if (deadline.expired()) {
            quiescence.complete(OwnerQuiescenceOutcome.INCOMPLETE);
            return false;
        }
        return quiescence.complete(java.util.Objects.requireNonNull(outcome));
    }

    public boolean claimFallback() {
        if (!claimed.compareAndSet(false, true)) return false;
        quiescence.complete(OwnerQuiescenceOutcome.INCOMPLETE);
        return true;
    }

    public void finish(TelemetryRuntime runtime) {
        if (draining.compareAndSet(false, true)) {
            Thread.ofPlatform().daemon().name("veiled-telemetry-owner-close").start(() -> {
                await(quiescence);
                quiescence.complete(OwnerQuiescenceOutcome.INCOMPLETE);
                if (runtime == null) completion.complete(null);
                else {
                    if (quiescence.getNow(OwnerQuiescenceOutcome.INCOMPLETE) == OwnerQuiescenceOutcome.INCOMPLETE)
                        runtime.ownerQuiescenceIncomplete();
                    runtime.closeFromOwner(deadline).whenComplete((ignored, failure) -> {
                        if (failure == null) completion.complete(null);
                        else completion.completeExceptionally(failure);
                    });
                }
            });
        }
        await(completion);
        if (runtime != null && !completion.isDone()) runtime.noteDrainIncomplete();
    }

    public boolean await(CompletableFuture<?> value) {
        long remaining = deadline.remainingNanos();
        if (remaining == 0) return value.isDone() && !value.isCompletedExceptionally();
        try {
            value.get(remaining, TimeUnit.NANOSECONDS);
            return true;
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | java.util.concurrent.CancellationException ignored) { }
        return false;
    }
}
