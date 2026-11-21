package net.methanium.veiled.client.performance;

/** Provisional client-thread budgets and dirty queue limits, to be tuned using playtest recordings. */
public record ClientPerformancePolicy(long voiceCaptureNanos, int voiceVisibilityCells, long voiceVisibilityNanos,
                                      int voiceDirtyCells, int voiceDirtyChunks, int voiceInvalidationUnits,
                                      long voiceInvalidationNanos) {
    public static final ClientPerformancePolicy DEFAULT =
        new ClientPerformancePolicy(2_000_000L, 512, 1_000_000L, 4096, 64, 512, 1_000_000L);

    public ClientPerformancePolicy {
        if (voiceCaptureNanos <= 0 || voiceVisibilityCells <= 0 || voiceVisibilityNanos <= 0
                || voiceDirtyCells <= 0 || voiceDirtyChunks <= 0 || voiceInvalidationUnits <= 0
                || voiceInvalidationNanos <= 0) {
            throw new IllegalArgumentException("Voice budgets must be positive");
        }
    }
}
