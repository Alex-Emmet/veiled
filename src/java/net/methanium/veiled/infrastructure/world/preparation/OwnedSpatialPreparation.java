package net.methanium.veiled.infrastructure.world.preparation;

import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.lobby.LobbyPreparationStage;

public final class OwnedSpatialPreparation {
    private final CompletableFuture<PreparedSpatialRuntime> result = new CompletableFuture<>();
    private final CompletableFuture<Void> settled = result.handle((ignored, failure) -> null);
    private CompletableFuture<Void> workersFinished = CompletableFuture.completedFuture(null);
    private Runnable cancelWorker = () -> {};
    private final Runnable cancelChunks;
    private boolean cancelled;
    private LobbyPreparationStage stage = LobbyPreparationStage.VERIFYING_ARTIFACTS;
    private long stageStartedNanos = System.nanoTime();

    OwnedSpatialPreparation(Runnable cancelChunks) {
        this.cancelChunks = cancelChunks;
    }

    public CompletableFuture<PreparedSpatialRuntime> result() { return result.copy(); }
    public CompletableFuture<Void> workersFinished() { return workersFinished.copy(); }
    public CompletableFuture<Void> settled() { return settled.copy(); }
    public LobbyPreparationStage stage() { return stage; }
    public long stageStartedNanos() { return stageStartedNanos; }

    public void cancel() {
        cancelled = true;
        cancelWorker.run();
        cancelChunks.run();
    }

    void trackWorker(WorldIoExecutor.CancellableSubmission<?> worker) {
        workersFinished = worker.workerFinished();
        cancelWorker = worker::cancel;
    }

    void advance(LobbyPreparationStage next) {
        if (cancelled) throw new java.util.concurrent.CancellationException("Lobby preparation cancelled");
        stage = next;
        stageStartedNanos = System.nanoTime();
    }

    void complete(PreparedSpatialRuntime prepared, Throwable failure) {
        if (failure == null) result.complete(prepared);
        else result.completeExceptionally(failure);
    }
}
