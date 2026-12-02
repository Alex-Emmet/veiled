package net.methanium.veiled.infrastructure.acoustic.search;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Set;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class IndexedAcousticPathfinder {
    private static final Direction[] DIRECTIONS = Direction.values();

    public IndexedAcousticDistanceField search(AcousticFieldRequest request) {
        return search(request, false);
    }

    IndexedAcousticDistanceField searchOnWorker(AcousticFieldRequest request) {
        return search(request, true);
    }

    private IndexedAcousticDistanceField search(AcousticFieldRequest request, boolean workerReads) {
        var key = request.key();
        var traversal = request.traversal();
        var listeners = request.listenerCells();
        var dependencies = new AcousticDependencyReceipt.Builder();
        try (var ignored = PerformanceTimer.start(PerformanceStage.ACOUSTIC_RUNTIME_SEARCH)) {
            var distances = costs();
            if (!traversal.contains(key.source())
                    || traversal.policy(key.source(), key.mode(), key.profile(), workerReads, dependencies).medium() != key.medium())
                return new IndexedAcousticDistanceField(distances, distances.size(), Set.of(), traversal.receipt(dependencies));

            var queues = new LongArrayFIFOQueue[key.maxCost() + 1];
            var remaining = new LongOpenHashSet(listeners.size());
            for (var listener : listeners) remaining.add(listener.asLong());
            var listenerCosts = costs();
            long start = key.source().asLong();
            distances.put(start, 0);
            enqueue(queues, 0, start);
            int popped = 0;
            int settled = 0;
            for (int cost = 0; cost < queues.length; cost++) {
                var queue = queues[cost];
                if (queue == null) continue;
                while (!queue.isEmpty()) {
                    if ((popped++ & 1023) == 0 && Thread.currentThread().isInterrupted()) throw new CancellationException();
                    long address = queue.dequeueLong();
                    if (cost != distances.get(address)) continue;
                    settled++;
                    if (remaining.remove(address)) listenerCosts.put(address, cost);
                    if (!listeners.isEmpty() && remaining.isEmpty()) {
                        var full = new IndexedAcousticDistanceField(distances, distances.size(), Set.of(), traversal.receipt(dependencies));
                        var projected = new IndexedAcousticDistanceField(listenerCosts, settled, listeners, traversal.receipt(dependencies));
                        if (full.estimatedBytes() > request.projectionThreshold() && projected.estimatedBytes() < full.estimatedBytes())
                            return projected;
                    }
                    expand(traversal, key, BlockPos.of(address), cost, queues, distances, workerReads, dependencies);
                }
                queues[cost] = null;
            }
            var full = new IndexedAcousticDistanceField(distances, distances.size(), Set.of(), traversal.receipt(dependencies));
            if (listeners.isEmpty() || full.estimatedBytes() <= request.projectionThreshold()) return full;
            var projected = new IndexedAcousticDistanceField(listenerCosts, settled, listeners, traversal.receipt(dependencies));
            return projected.estimatedBytes() < full.estimatedBytes() ? projected : full;
        }
    }

    public IndexedAcousticDistanceField search(IndexedAcousticTraversal traversal, BlockPos source, AcousticMedium medium,
            AcousticMode mode, AcousticListeningProfile profile) {
        return search(new AcousticFieldRequest(new AcousticFieldKey(source, medium, mode, profile, 0, 0), traversal));
    }

    private static void expand(IndexedAcousticTraversal traversal, AcousticFieldKey key, BlockPos from, int cost,
            LongArrayFIFOQueue[] queues, Long2IntOpenHashMap distances, boolean workerReads, AcousticDependencyReceipt.Builder dependencies) {
        if (cost == key.maxCost()) return;
        var fromPolicy = traversal.policy(from, key.mode(), key.profile(), workerReads, dependencies);
        for (var direction : DIRECTIONS) {
            var next = from.relative(direction);
            if (!traversal.contains(next)) continue;
            long address = next.asLong();
            if (distances.get(address) <= cost + AcousticConstants.STEP_COST) continue;
            var toPolicy = traversal.policy(next, key.mode(), key.profile(), workerReads, dependencies);
            int edge = AcousticCellPolicy.edgeCost(fromPolicy, toPolicy, direction, key.medium());
            if (edge == AcousticConstants.IMPASSABLE) continue;
            int total = cost + edge;
            if (total > key.maxCost() || total >= distances.get(address)) continue;
            distances.put(address, total);
            enqueue(queues, total, address);
        }
    }

    private static Long2IntOpenHashMap costs() {
        var costs = new Long2IntOpenHashMap();
        costs.defaultReturnValue(AcousticConstants.IMPASSABLE);
        return costs;
    }

    private static void enqueue(LongArrayFIFOQueue[] queues, int cost, long address) {
        if (queues[cost] == null) queues[cost] = new LongArrayFIFOQueue();
        queues[cost].enqueue(address);
    }
}
