package net.methanium.veiled.infrastructure.world.preparation;

/** Pending startup owns this job until activation transfers it to the runtime registry. */
public final class MatchChunkPreparation {
    private MatchChunkReadiness readiness;
    private final ChunkPreparationHandle handle;
    private final java.util.List<ChunkPreparationHandle> required = new java.util.ArrayList<>();
    private boolean transferred, cancelled;
    MatchChunkPreparation(MatchChunkReadiness readiness, ChunkPreparationHandle handle) {
        this.readiness = readiness; this.handle = handle;
    }
    public MatchChunkReadiness readiness() { return readiness; }
    public int completedChunks() { return handle.completedChunks(); }
    public int requiredChunks() { return handle.requiredChunks(); }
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
    public void release() { cancel(); }
}
