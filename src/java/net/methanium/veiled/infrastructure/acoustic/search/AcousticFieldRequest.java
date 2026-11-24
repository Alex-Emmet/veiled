package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.Set;
import net.minecraft.core.BlockPos;

public record AcousticFieldRequest(AcousticFieldKey key, IndexedAcousticTraversal traversal,
        Set<BlockPos> listenerCells, long projectionThreshold) {
    public AcousticFieldRequest {
        listenerCells = listenerCells.stream().map(BlockPos::immutable)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public AcousticFieldRequest(AcousticFieldKey key, IndexedAcousticTraversal traversal) {
        this(key, traversal, Set.of(), Long.MAX_VALUE);
    }
}
