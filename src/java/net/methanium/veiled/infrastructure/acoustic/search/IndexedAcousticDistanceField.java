package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.core.BlockPos;

public final class IndexedAcousticDistanceField {
    private final AcousticGrid grid;
    private final Int2IntOpenHashMap distances;
    // Package-owned map is transferred from the search, never exposed or mutated afterward.
    IndexedAcousticDistanceField(AcousticGrid grid, Int2IntOpenHashMap owned) { this.grid = grid; distances = owned; }
    public int costAt(int index) { return distances.get(index); }
    public int costAt(BlockPos pos) { return costAt(grid.index(pos)); }
    public int visitedCells() { return distances.size(); }
    public long estimatedBytes() { return 128L + 32L * distances.size(); }
}
