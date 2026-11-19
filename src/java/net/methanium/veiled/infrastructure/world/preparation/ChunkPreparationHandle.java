package net.methanium.veiled.infrastructure.world.preparation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

public final class ChunkPreparationHandle {
    private final int requiredChunks;
    private final AtomicInteger completedChunks;
    private final PreparedChunkLease lease;
    private final CompletableFuture<PreparedChunkLease> future;
    private final Runnable cancelWork;

    ChunkPreparationHandle(int requiredChunks, AtomicInteger completedChunks, PreparedChunkLease lease,
            CompletableFuture<PreparedChunkLease> future) {
        this(requiredChunks, completedChunks, lease, future, () -> {});
    }
    ChunkPreparationHandle(int requiredChunks, AtomicInteger completedChunks, PreparedChunkLease lease,
            CompletableFuture<PreparedChunkLease> future, Runnable cancelWork) {
        this.requiredChunks = requiredChunks;
        this.completedChunks = completedChunks;
        this.lease = lease;
        this.future = future;
        this.cancelWork = cancelWork;
    }

    public int requiredChunks() { return requiredChunks; }
    public int completedChunks() { return completedChunks.get(); }
    public CompletableFuture<PreparedChunkLease> future() { return future; }

    public void cancel() {
        cancelWork.run();
        future.cancel(false);
        lease.release();
    }
}
