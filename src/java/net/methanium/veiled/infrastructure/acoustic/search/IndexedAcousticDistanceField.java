package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.Set;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;

public final class IndexedAcousticDistanceField {
    private final Long2IntOpenHashMap distances;
    private final int visitedCells;
    private final Set<BlockPos> listenerCells;

    IndexedAcousticDistanceField(Long2IntOpenHashMap owned) {
        this(owned, owned.size(), Set.of());
    }

    IndexedAcousticDistanceField(Long2IntOpenHashMap owned, int visitedCells, Set<BlockPos> listenerCells) {
        distances = owned;
        this.visitedCells = visitedCells;
        this.listenerCells = listenerCells;
    }

    public int costAt(BlockPos pos) { return distances.get(pos.asLong()); }
    public int visitedCells() { return visitedCells; }
    public boolean projected() { return !listenerCells.isEmpty(); }
    public boolean covers(Set<BlockPos> currentListeners) { return !projected() || listenerCells.equals(currentListeners); }
    public long estimatedBytes() { return 128L + 40L * distances.size() + 48L * listenerCells.size(); }
}
