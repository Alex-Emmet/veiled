package net.methanium.veiled.infrastructure.world.preparation;

import java.util.Set;

public record MatchChunkPlan(Set<Long> initialPositions, Set<Long> phasePositions, Set<Long> background) {
    public MatchChunkPlan {
        initialPositions = Set.copyOf(initialPositions);
        phasePositions = Set.copyOf(phasePositions);
        background = Set.copyOf(background);
    }
    public java.util.List<Long> ordered() {
        var result = new java.util.ArrayList<Long>();
        for (var group : java.util.List.of(initialPositions, phasePositions, background))
            group.stream().sorted().forEach(result::add);
        return java.util.List.copyOf(result);
    }
}
