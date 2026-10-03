package net.methanium.veiled.world;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

public final class ChunkPreparationHandle {
    private final int requiredChunks;
    private final AtomicInteger completedChunks;
    private final PreparedChunkLease lease;
    private final CompletableFuture<PreparedChunkLease> future;

    ChunkPreparationHandle(int requiredChunks, AtomicInteger completedChunks, PreparedChunkLease lease,
            CompletableFuture<PreparedChunkLease> future) {
        this.requiredChunks = requiredChunks;
        this.completedChunks = completedChunks;
        this.lease = lease;
        this.future = future;
    }

    public int requiredChunks() { return requiredChunks; }
    public int completedChunks() { return completedChunks.get(); }
    public CompletableFuture<PreparedChunkLease> future() { return future; }

    public void cancel() {
        future.cancel(false);
        lease.release();
    }
}
