package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.Direction;
import net.methanium.veiled.debug.performance.*;

public final class IndexedAcousticPathfinder {
    private static final Direction[] DIRECTIONS = Direction.values();

    public IndexedAcousticDistanceField search(AcousticFieldRequest request) {
        var key = request.key();
        var field = search(request.grid(), request.traversal(), key.sourceIndex(), key.medium(), key.mode(), key.profile(), key.maxCost());
        if (request.listenerCells().isEmpty() || field.estimatedBytes() <= request.projectionThreshold()) return field;
        return field.project(request.listenerCells());
    }

    public IndexedAcousticDistanceField search(AcousticGrid grid, IndexedAcousticTraversal traversal, int source,
            AcousticMedium medium, AcousticMode mode) {
        return search(grid, traversal, source, medium, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
    }
    public IndexedAcousticDistanceField search(AcousticGrid grid, IndexedAcousticTraversal traversal, int source,
            AcousticMedium medium, AcousticMode mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        return search(grid, traversal, source, medium, mode, profile, profile.maxCost());
    }
    public IndexedAcousticDistanceField search(AcousticGrid grid, IndexedAcousticTraversal traversal, int source,
            AcousticMedium medium, AcousticMode mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile,
            int maxCost) {
        if (maxCost < 0 || maxCost > 256) throw new IllegalArgumentException("Invalid acoustic search budget");
        try (var ignored = PerformanceTimer.start(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH)) {
            var distances = new Int2IntOpenHashMap();
            distances.defaultReturnValue(AcousticConstants.IMPASSABLE);
            if (source < 0 || traversal.mediumAt(source, mode, profile) != medium) return new IndexedAcousticDistanceField(grid, distances);
            // High bits sort by cost. The low bits carry the stable cell index, with no queued Node allocation.
            var queue = new LongHeapPriorityQueue();
            distances.put(source, 0);
            queue.enqueue(Integer.toUnsignedLong(source));
            int visited = 0;
            while (!queue.isEmpty()) {
                if ((visited++ & 1023) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                long current = queue.dequeueLong();
                int index = (int) current, cost = (int) (current >>> 32);
                if (cost != distances.get(index)) continue;
                for (var direction : DIRECTIONS) {
                    int next = grid.neighbor(index, direction);
                    if (next < 0) continue;
                    int edge = traversal.traversalCost(index, next, direction, medium, mode, profile);
                    if (edge == AcousticConstants.IMPASSABLE) continue;
                    int total = cost + edge;
                    if (total > maxCost || total >= distances.get(next)) continue;
                    distances.put(next, total);
                    queue.enqueue(((long) total << 32) | Integer.toUnsignedLong(next));
                }
            }
            return new IndexedAcousticDistanceField(grid, distances);
        }
    }
}
