package net.methanium.veiled.infrastructure.world.preparation;

/** @param captureColumns columns one capture may hold. Each stays for several ticks until its storage has settled */
public record PreparationLimits(int outstandingChunks, int participantsPerTick, long participantNanosPerTick,
        int borderBlocksPerTick, long borderNanosPerTick, int geometryWorkers, int geometryQueueCapacity,
        int chunkPageSize, int chunkCandidateBudget, int chunkAdmittedPages, int chunkSubmissionsPerTick,
        int chunkCompletionsPerTick, long chunkNanosPerTick, int chunkReleasesPerTick, int maxEditorWorkspaces,
        int portalUnitsPerTick, long portalNanosPerTick, int captureColumns) {
    public PreparationLimits(int chunks, int participants, long participantNanos, int borders, long borderNanos) {
        this(chunks, participants, participantNanos, borders, borderNanos,
            defaultGeometryWorkers(), defaultGeometryQueueCapacity(defaultGeometryWorkers()));
    }

    public static int defaultGeometryWorkers() {
        return Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
    }

    public static int defaultGeometryQueueCapacity(int workers) {
        return Math.clamp(2L * workers, 16, 4096);
    }

    public PreparationLimits(int chunks, int participants, long participantNanos, int borders, long borderNanos,
            int workers, int queueCapacity) {
        this(chunks, participants, participantNanos, borders, borderNanos, workers, queueCapacity,
            128, 1024, 1, 32, 64, 2_000_000, 128, 16);
    }

    public PreparationLimits(int outstandingChunks, int participantsPerTick, long participantNanosPerTick,
            int borderBlocksPerTick, long borderNanosPerTick, int geometryWorkers, int geometryQueueCapacity,
            int chunkPageSize, int chunkCandidateBudget, int chunkAdmittedPages, int chunkSubmissionsPerTick,
            int chunkCompletionsPerTick, long chunkNanosPerTick, int chunkReleasesPerTick, int maxEditorWorkspaces) {
        this(outstandingChunks, participantsPerTick, participantNanosPerTick, borderBlocksPerTick, borderNanosPerTick,
            geometryWorkers, geometryQueueCapacity, chunkPageSize, chunkCandidateBudget, chunkAdmittedPages,
            chunkSubmissionsPerTick, chunkCompletionsPerTick, chunkNanosPerTick, chunkReleasesPerTick, maxEditorWorkspaces,
            32, 2_000_000, outstandingChunks);
    }

    public static final PreparationLimits DEFAULT = new PreparationLimits(8, 2, 2_000_000, 128, 2_000_000);
    public PreparationLimits {
        if (outstandingChunks < 1 || outstandingChunks > 1024 || participantsPerTick < 1 || participantsPerTick > 1024
                || participantNanosPerTick < 1 || borderBlocksPerTick < 1 || borderNanosPerTick < 1
                || geometryWorkers < 1 || geometryQueueCapacity < 1 || geometryQueueCapacity > 4096
                || chunkPageSize < 1 || chunkPageSize > 65536 || chunkCandidateBudget < 1
                || chunkAdmittedPages < 1 || chunkAdmittedPages > 64 || chunkSubmissionsPerTick < 1 || chunkCompletionsPerTick < 1
                || chunkNanosPerTick < 1 || chunkReleasesPerTick < 1 || maxEditorWorkspaces < 1
                || portalUnitsPerTick < 1 || portalNanosPerTick < 1 || captureColumns < 1 || captureColumns > 1024)
            throw new IllegalArgumentException("Invalid world preparation limits");
    }
}
