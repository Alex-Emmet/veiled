package net.methanium.veiled.infrastructure.world.preparation;

import java.util.Set;
import net.methanium.veiled.map.model.geometry.PlayArea;

public final class MatchChunkPlan {
    private final Set<Long> initialPositions, phasePositions;
    private final Iterable<Long> backgroundMarkers;
    private final PlayArea area;

    public MatchChunkPlan(Set<Long> initialPositions, Set<Long> phasePositions, Set<Long> background) {
        this(initialPositions, phasePositions, Set.copyOf(background), null);
    }

    MatchChunkPlan(Set<Long> initialPositions, Set<Long> phasePositions, Iterable<Long> background, PlayArea area) {
        this.initialPositions = Set.copyOf(initialPositions);
        this.phasePositions = Set.copyOf(phasePositions);
        this.backgroundMarkers = background;
        this.area = area;
    }

    public Set<Long> initialPositions() { return initialPositions; }
    public Set<Long> phasePositions() { return phasePositions; }

    ChunkPlanReader reader(ChunkPlanIdentity identity) {
        return new GeometryChunkPlanReader(identity, initialPositions, phasePositions, backgroundMarkers, area);
    }
}
