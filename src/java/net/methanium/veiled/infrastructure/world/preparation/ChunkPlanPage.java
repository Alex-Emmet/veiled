package net.methanium.veiled.infrastructure.world.preparation;

import java.util.List;
import java.util.Set;

public record ChunkPlanPage(ChunkPlanIdentity identity, long ordinal, PlanAvailability availability,
        List<PlannedChunk> entries, long examinedCandidates, Set<ChunkPriority> sealedPriorities) {
    public ChunkPlanPage {
        java.util.Objects.requireNonNull(identity);
        java.util.Objects.requireNonNull(availability);
        entries = List.copyOf(entries);
        sealedPriorities = Set.copyOf(sealedPriorities);
        if (ordinal < 0 || examinedCandidates < entries.size()) throw new IllegalArgumentException("Invalid plan counts");
        if (availability == PlanAvailability.PENDING && (!entries.isEmpty() || !sealedPriorities.isEmpty()
                || examinedCandidates != 0)) throw new IllegalArgumentException("Pending page contains work");
        if (availability == PlanAvailability.EXHAUSTED && sealedPriorities.size() != ChunkPriority.values().length)
            throw new IllegalArgumentException("Exhaustion must seal every priority");
    }
}
