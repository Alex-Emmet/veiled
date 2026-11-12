package net.methanium.veiled.game.resolution;

/** Engine-neutral measurements. Observers cannot participate in rule decisions. */
public interface ResolutionObserver {
    record Observation(ResolutionStatus status, long executionNanos, long candidatesProcessed,
            long cascadeCandidates, long cascadeEvents, int pendingBatches, int pendingEffects, int promptCandidates) {}
    ResolutionObserver NONE = new ResolutionObserver() {};
    default void observed(Observation observation) {}
    default void failed(String reason, Throwable cause) {}
}
