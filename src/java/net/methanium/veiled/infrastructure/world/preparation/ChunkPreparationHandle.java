package net.methanium.veiled.infrastructure.world.preparation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

public final class ChunkPreparationHandle {
    private final java.util.function.LongSupplier requiredChunks;
    private final AtomicLong completedChunks;
    private final PreparedChunkLease lease;
    private final CompletableFuture<PreparedChunkLease> future;
    private final Runnable cancelWork;
    private final CompletableFuture<Void> workSettled;
    private final java.util.function.LongSupplier examinedCandidates;

    ChunkPreparationHandle(long requiredChunks, AtomicLong completedChunks, PreparedChunkLease lease,
            CompletableFuture<PreparedChunkLease> future) {
        this(requiredChunks, completedChunks, lease, future, () -> {});
    }
    ChunkPreparationHandle(long requiredChunks, AtomicLong completedChunks, PreparedChunkLease lease,
            CompletableFuture<PreparedChunkLease> future, Runnable cancelWork) {
        this(() -> requiredChunks, completedChunks, lease, future, cancelWork);
    }

    ChunkPreparationHandle(java.util.function.LongSupplier requiredChunks, AtomicLong completedChunks,
            PreparedChunkLease lease, CompletableFuture<PreparedChunkLease> future, Runnable cancelWork) {
        this(requiredChunks, completedChunks, lease, future, cancelWork, CompletableFuture.completedFuture(null), () -> 0);
    }

    ChunkPreparationHandle(java.util.function.LongSupplier requiredChunks, AtomicLong completedChunks,
            PreparedChunkLease lease, CompletableFuture<PreparedChunkLease> future, Runnable cancelWork,
            CompletableFuture<Void> workSettled, java.util.function.LongSupplier examinedCandidates) {
        this.requiredChunks = requiredChunks;
        this.completedChunks = completedChunks;
        this.lease = lease;
        this.future = future;
        this.cancelWork = cancelWork;
        this.workSettled = workSettled;
        this.examinedCandidates = examinedCandidates;
    }

    public long examinedCandidates() { return examinedCandidates.getAsLong(); }

    public CompletableFuture<Void> releaseCompletion() { return lease.releaseCompletion(); }
    void retireChunk(long packed, Runnable acknowledged) { lease.retireChunk(packed, acknowledged); }
    public CompletableFuture<Void> settlement() {
        return CompletableFuture.allOf(workSettled, lease.releaseCompletion());
    }

    public long requiredChunks() { return requiredChunks.getAsLong(); }
    public long completedChunks() { return completedChunks.get(); }
    public CompletableFuture<PreparedChunkLease> future() { return future; }

    public void cancel() {
        cancelWork.run();
        future.cancel(false);
        lease.release();
    }
}
