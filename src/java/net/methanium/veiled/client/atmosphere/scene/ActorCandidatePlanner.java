package net.methanium.veiled.client.atmosphere.scene;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

final class ActorCandidatePlanner {
    record Candidate<T>(T source, int sortKey, boolean near, double distanceSquared) {}

    private ActorCandidatePlanner() {}

    static <T> ActorCoveragePlan<T> plan(Iterable<T> sources, Function<T, Candidate<T>> describe, int capacity,
            BooleanSupplier hasTime) {
        Comparator<Candidate<T>> priority = Comparator.<Candidate<T>, Boolean>comparing(Candidate::near).reversed()
            .thenComparingDouble(Candidate::distanceSquared).thenComparingInt(Candidate::sortKey);
        var candidates = new PriorityQueue<Candidate<T>>(capacity, priority.reversed());
        var evicted = new ArrayList<Candidate<T>>();
        boolean discoveryStopped = false;

        for (var source : sources) {
            if (!hasTime.getAsBoolean()) {
                discoveryStopped = true;
                break;
            }
            var candidate = describe.apply(source);
            if (candidate == null) continue;

            if (candidates.size() == capacity) {
                if (priority.compare(candidate, candidates.element()) >= 0) {
                    evicted.add(candidate);
                    continue;
                }
                evicted.add(candidates.remove());
            }
            candidates.add(candidate);
        }
        return new ActorCoveragePlan<>(candidates.stream().sorted(priority).toList(), evicted, discoveryStopped);
    }
}
