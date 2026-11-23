package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.core.BlockPos;

public final class IndexedAcousticDistanceField {
    private final AcousticGrid grid;
    private final Int2IntOpenHashMap distances;
    private final int visitedCells;
    private final Set<Integer> listenerCells;

    IndexedAcousticDistanceField(AcousticGrid grid, Int2IntOpenHashMap owned) {
        this(grid, owned, owned.size(), Set.of());
    }

    private IndexedAcousticDistanceField(AcousticGrid grid, Int2IntOpenHashMap owned, int visitedCells, Set<Integer> listenerCells) {
        this.grid = grid;
        distances = owned;
        this.visitedCells = visitedCells;
        this.listenerCells = listenerCells;
    }

    public int costAt(int index) { return distances.get(index); }
    public int costAt(BlockPos pos) { return costAt(grid.index(pos)); }
    public int visitedCells() { return visitedCells; }
    public boolean projected() { return !listenerCells.isEmpty(); }
    public boolean covers(Set<Integer> currentListeners) { return !projected() || listenerCells.equals(currentListeners); }
    public long estimatedBytes() { return 128L + 32L * distances.size() + 24L * listenerCells.size(); }

    IndexedAcousticDistanceField project(Set<Integer> listeners) {
        var costs = new Int2IntOpenHashMap(listeners.size());
        costs.defaultReturnValue(AcousticConstants.IMPASSABLE);
        for (int index : listeners) {
            int cost = distances.get(index);
            if (cost != AcousticConstants.IMPASSABLE) costs.put(index, cost);
        }
        var projected = new IndexedAcousticDistanceField(grid, costs, visitedCells, listeners);
        return projected.estimatedBytes() < estimatedBytes() ? projected : this;
    }
}
