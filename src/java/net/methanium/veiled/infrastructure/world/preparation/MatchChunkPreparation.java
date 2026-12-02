package net.methanium.veiled.infrastructure.world.preparation;

/** Pending startup owns this job until activation transfers it to the runtime registry. */
public final class MatchChunkPreparation {
    private MatchChunkReadiness readiness;
    private final ChunkPreparationHandle handle;
    private final java.util.List<ChunkPreparationHandle> required = new java.util.ArrayList<>();
    private final java.util.Set<Long> initialPositions;
    private boolean transferred, cancelled;

    MatchChunkPreparation(MatchChunkReadiness readiness, ChunkPreparationHandle handle) {
        this(readiness, handle, java.util.Set.of());
    }

    MatchChunkPreparation(MatchChunkReadiness readiness, ChunkPreparationHandle handle, java.util.Set<Long> initialPositions) {
        this.readiness = readiness; this.handle = handle;
        this.initialPositions = initialPositions;
    }

    java.util.Iterator<Long> requiredMembership() {
        return java.util.stream.Stream.concat(initialPositions.stream(), required.stream()
            .flatMap(additional -> additional.future().join().chunks().stream())).iterator();
    }

    public MatchChunkReadiness readiness() { return readiness; }
    public long examinedCandidates() { return handle.examinedCandidates(); }
    public long completedChunks() { return handle.completedChunks(); }
    public long requiredChunks() { return handle.requiredChunks(); }
    /** Artifact-derived entrance chunks are required before physical portal ownership is installed. */
    public void require(ChunkPreparationHandle additional) {
        if (cancelled || transferred) { additional.cancel(); throw new IllegalStateException("Chunk preparation is no longer pending"); }
        required.add(additional);
        var ready = additional.future().thenApply(ignored -> (Void) null);
        readiness = new MatchChunkReadiness(readiness.initialReady(),
            java.util.concurrent.CompletableFuture.allOf(readiness.phaseReady(), ready),
            java.util.concurrent.CompletableFuture.allOf(readiness.allReady(), ready));
    }
    public void transferToRuntime() {
        if (cancelled || transferred) throw new IllegalStateException("Chunk preparation is no longer pending");
        transferred = true;
    }
    public void cancel() {
        if (cancelled) return;
        cancelled = true; handle.cancel(); required.forEach(ChunkPreparationHandle::cancel);
    }
    public java.util.concurrent.CompletableFuture<Void> releaseCompletion() {
        return java.util.concurrent.CompletableFuture.allOf(
            java.util.stream.Stream.concat(java.util.stream.Stream.of(handle), required.stream())
                .map(ChunkPreparationHandle::releaseCompletion).toArray(java.util.concurrent.CompletableFuture[]::new));
    }
    public java.util.concurrent.CompletableFuture<Void> settlement() {
        return java.util.concurrent.CompletableFuture.allOf(
            java.util.stream.Stream.concat(java.util.stream.Stream.of(handle), required.stream())
                .map(ChunkPreparationHandle::settlement).toArray(java.util.concurrent.CompletableFuture[]::new));
    }
    public void release() { cancel(); }
}
