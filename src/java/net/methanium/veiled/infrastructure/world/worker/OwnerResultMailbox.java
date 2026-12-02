package net.methanium.veiled.infrastructure.world.worker;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public final class OwnerResultMailbox<T> implements AutoCloseable {
    public record Result<T>(T value, Throwable failure) {}

    private enum State { WAITING, OFFERED, TAKEN, CLOSED_WAITING, CLOSED }

    private final WorldIoExecutor.CancellableSubmission<T> work;
    private final Consumer<T> discard;
    private final CompletableFuture<Void> ownershipSettled = new CompletableFuture<>();
    private final CompletableFuture<Void> settled;
    private State state = State.WAITING;
    private Result<T> offered;

    public OwnerResultMailbox(WorldIoExecutor.CancellableSubmission<T> work, Consumer<T> discard) {
        this.work = Objects.requireNonNull(work);
        this.discard = Objects.requireNonNull(discard);
        settled = CompletableFuture.allOf(ownershipSettled, work.workerFinished(), work.cleanupFinished());
        work.completion().whenComplete(this::receive);
    }

    private void receive(T value, Throwable failure) {
        synchronized (this) {
            if (state == State.WAITING) {
                offered = new Result<>(value, failure);
                state = State.OFFERED;
                return;
            }
            if (state != State.CLOSED_WAITING) throw new IllegalStateException("Worker already offered a result");
            state = State.CLOSED;
        }
        discardAndSettle(value);
    }

    public Result<T> takeAfterWorkerReturned() {
        if (!work.workerFinished().isDone()) return null;
        Result<T> result;
        synchronized (this) {
            if (state != State.OFFERED) return null;
            result = offered;
            offered = null;
            state = State.TAKEN;
        }
        ownershipSettled.complete(null);
        return result;
    }

    @Override
    public void close() {
        Result<T> unclaimed;
        synchronized (this) {
            if (state == State.WAITING) {
                state = State.CLOSED_WAITING;
                unclaimed = null;
            } else if (state == State.OFFERED) {
                unclaimed = offered;
                offered = null;
                state = State.CLOSED;
            } else {
                return;
            }
        }
        work.cancel();
        if (unclaimed != null) discardAndSettle(unclaimed.value());
    }

    private void discardAndSettle(T value) {
        try {
            if (value != null) discard.accept(value);
            ownershipSettled.complete(null);
        } catch (Throwable failure) {
            ownershipSettled.completeExceptionally(failure);
        }
    }

    public CompletableFuture<Void> workerReturned() { return work.workerFinished().copy(); }
    public CompletableFuture<Void> settled() { return settled.copy(); }

    public CompletableFuture<Void> otherWorkers(WorldIoExecutor executor) { return executor.workersApartFrom(work); }
}
