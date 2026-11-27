package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.Set;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;

public final class IndexedAcousticDistanceField {
    private final Long2IntOpenHashMap distances;
    private final int visitedCells;
    private final Set<BlockPos> listenerCells;
    private final AcousticDependencyReceipt receipt;

    IndexedAcousticDistanceField(Long2IntOpenHashMap owned) {
        this(owned, owned.size(), Set.of());
    }

    IndexedAcousticDistanceField(Long2IntOpenHashMap owned, int visitedCells, Set<BlockPos> listenerCells) {
        this(owned, visitedCells, listenerCells, null);
    }

    IndexedAcousticDistanceField(Long2IntOpenHashMap owned, int visitedCells, Set<BlockPos> listenerCells,
            AcousticDependencyReceipt receipt) {
        distances = owned;
        this.visitedCells = visitedCells;
        this.listenerCells = listenerCells;
        this.receipt = receipt;
    }

    public boolean current(IndexedAcousticTraversal traversal) { return receipt != null && receipt.current(traversal); }

    public boolean unaffectedByChunk(long chunk) { return receipt != null && !receipt.touchesChunk(chunk); }

    public int costAt(BlockPos pos) { return distances.get(pos.asLong()); }
    public int visitedCells() { return visitedCells; }
    public boolean projected() { return !listenerCells.isEmpty(); }
    public boolean covers(Set<BlockPos> currentListeners) { return !projected() || listenerCells.equals(currentListeners); }
    public long estimatedBytes() { return (receipt == null ? 0 : receipt.estimatedBytes()) + 128L + 40L * distances.size() + 48L * listenerCells.size(); }
}
