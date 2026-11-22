package net.methanium.veiled.infrastructure.world.preparation;

import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.methanium.veiled.server.lobby.LobbyPreparationStage;

public final class OwnedSpatialPreparation {
    private final CompletableFuture<PreparedSpatialRuntime> result = new CompletableFuture<>();
    private final CompletableFuture<Void> settled = result.handle((ignored, failure) -> null);
    private final CompletableFuture<Void> workersFinished;
    private final CompletableFuture<Void> artifactCleanup;
    private final Runnable cancel;
    private final LongSupplier clock;
    private LobbyPreparationStage stage = LobbyPreparationStage.VERIFYING_ARTIFACTS;
    private long stageStartedNanos;

    OwnedSpatialPreparation(CompletableFuture<Void> workersFinished, CompletableFuture<Void> artifactCleanup,
            Runnable cancel) {
        this(workersFinished, artifactCleanup, cancel, System::nanoTime);
    }

    OwnedSpatialPreparation(CompletableFuture<Void> workersFinished, CompletableFuture<Void> artifactCleanup,
            Runnable cancel, LongSupplier clock) {
        this.workersFinished = Objects.requireNonNull(workersFinished);
        this.artifactCleanup = Objects.requireNonNull(artifactCleanup);
        this.cancel = Objects.requireNonNull(cancel);
        this.clock = Objects.requireNonNull(clock);
        stageStartedNanos = clock.getAsLong();
    }

    public CompletableFuture<PreparedSpatialRuntime> result() { return result.copy(); }
    public CompletableFuture<Void> workersFinished() { return workersFinished.copy(); }
    public CompletableFuture<Void> settled() { return settled.copy(); }
    public CompletableFuture<Void> artifactCleanup() { return artifactCleanup.copy(); }
    public LobbyPreparationStage stage() { return stage; }

    public boolean timedOut(long timeoutMillis) {
        return clock.getAsLong() - stageStartedNanos > TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
    }

    public void cancel() {
        result.completeExceptionally(new CancellationException("Lobby preparation cancelled"));
        cancel.run();
    }

    boolean terminal() { return result.isDone(); }

    void advance(LobbyPreparationStage next) {
        stage = Objects.requireNonNull(next);
        stageStartedNanos = clock.getAsLong();
    }

    void complete(PreparedSpatialRuntime prepared) { result.complete(prepared); }

    void fail(Throwable failure) { result.completeExceptionally(failure); }
}
