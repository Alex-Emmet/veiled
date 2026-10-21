package net.methanium.veiled.acoustic;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.core.Direction;
import net.methanium.veiled.debug.performance.*;

public final class IndexedAcousticPathfinder {
    private static final Direction[] DIRECTIONS = Direction.values();
    public IndexedAcousticDistanceField search(AcousticGrid grid, IndexedAcousticTraversal traversal, int source,
            AcousticMedium medium, AcousticMode mode) {
        try (var ignored = PerformanceTimer.start(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH)) {
            var distances = new Int2IntOpenHashMap();
            distances.defaultReturnValue(AcousticConstants.IMPASSABLE);
            if (source < 0 || traversal.mediumAt(source, mode) != medium) return new IndexedAcousticDistanceField(grid, distances);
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
                    int edge = traversal.traversalCost(index, next, direction, medium, mode);
                    if (edge == AcousticConstants.IMPASSABLE) continue;
                    int total = cost + edge;
                    if (total > AcousticConstants.MAX_HEARING_COST || total >= distances.get(next)) continue;
                    distances.put(next, total);
                    queue.enqueue(((long) total << 32) | Integer.toUnsignedLong(next));
                }
            }
            return new IndexedAcousticDistanceField(grid, distances);
        }
    }
}
