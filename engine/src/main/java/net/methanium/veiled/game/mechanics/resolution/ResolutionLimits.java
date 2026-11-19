package net.methanium.veiled.game.mechanics.resolution;

/** Candidate checks count as work, including candidates which do not match an event. */
public record ResolutionLimits(long maxCandidatesPerTick, long maxCandidatesPerCascade, long maxEventsPerCascade) {
    public ResolutionLimits {
        if (maxCandidatesPerTick < 1 || maxCandidatesPerCascade < maxCandidatesPerTick || maxEventsPerCascade < 1) {
            throw new IllegalArgumentException("Resolution limits must be positive and the cascade budget must cover a tick");
        }
    }

    public static ResolutionLimits configured() {
        return new ResolutionLimits(Long.getLong("veiled.resolution.candidatesPerTick", 10_000L),
            Long.getLong("veiled.resolution.candidatesPerCascade", 1_000_000L),
            Long.getLong("veiled.resolution.eventsPerCascade", 10_000L));
    }
}
