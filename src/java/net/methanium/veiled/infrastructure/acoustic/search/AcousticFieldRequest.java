package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;

public record AcousticFieldRequest(AcousticFieldKey key, AcousticGrid grid, IndexedAcousticTraversal traversal,
        Set<Integer> listenerCells, long projectionThreshold) {
    public AcousticFieldRequest {
        listenerCells = Set.copyOf(listenerCells);
    }

    public AcousticFieldRequest(AcousticFieldKey key, AcousticGrid grid, IndexedAcousticTraversal traversal) {
        this(key, grid, traversal, Set.of(), Long.MAX_VALUE);
    }
}
