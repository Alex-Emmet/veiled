package net.methanium.veiled.game.mechanics.resolution;

/** Separate limits for rule dispatch and the search work within one candidate. */
public record ResolutionLimits(long maxCandidatesPerTick, long maxCandidatesPerCascade, long maxEventsPerCascade,
        long maxOperationsPerTick, long maxOperationsPerCascade) {
    private static final long OPERATIONS_PER_TICK = 100_000;
    private static final long OPERATIONS_PER_CASCADE = 10_000_000;

    public ResolutionLimits(long maxCandidatesPerTick, long maxCandidatesPerCascade, long maxEventsPerCascade) {
        this(maxCandidatesPerTick, maxCandidatesPerCascade, maxEventsPerCascade, OPERATIONS_PER_TICK, OPERATIONS_PER_CASCADE);
    }

    public ResolutionLimits {
        if (maxCandidatesPerTick < 1 || maxCandidatesPerCascade < maxCandidatesPerTick || maxEventsPerCascade < 1
                || maxOperationsPerTick < 1 || maxOperationsPerCascade < maxOperationsPerTick) {
            throw new IllegalArgumentException("Resolution limits must be positive and the cascade budget must cover a tick");
        }
    }

    public static ResolutionLimits configured() {
        return new ResolutionLimits(Long.getLong("veiled.resolution.candidatesPerTick", 10_000L),
            Long.getLong("veiled.resolution.candidatesPerCascade", 1_000_000L),
            Long.getLong("veiled.resolution.eventsPerCascade", 10_000L),
            Long.getLong("veiled.resolution.operationsPerTick", OPERATIONS_PER_TICK),
            Long.getLong("veiled.resolution.operationsPerCascade", OPERATIONS_PER_CASCADE));
    }
}
