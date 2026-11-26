package net.methanium.veiled.game.mechanics.resolution;

/** Engine-neutral measurements. Observers cannot participate in rule decisions. */
public interface ResolutionObserver {
    record Observation(ResolutionStatus status, long executionNanos, long candidatesProcessed,
            long cascadeCandidates, long cascadeEvents, int pendingBatches, int pendingEffects, int promptCandidates,
            boolean timeOverrun) {}
    enum FailureKind { CANDIDATE_LIMIT_EXCEEDED, EVENT_LIMIT_EXCEEDED, DISPATCH_FAILED, ADMIN_MUTATION_FAILED, EVALUATION_FAILED, WORK_LIMIT_EXCEEDED, EFFECT_APPLICATION_FAILED }
    record Failure(FailureKind kind, long cascadeCandidates, long cascadeEvents, int pendingBatches,
            int pendingEffects, int promptCandidates, Throwable cause) { }
    ResolutionObserver NONE = new ResolutionObserver() {};
    default void observed(Observation observation) {}
    default void failed(Failure failure) {}
}
