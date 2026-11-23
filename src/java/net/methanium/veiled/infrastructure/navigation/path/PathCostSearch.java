package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;

final class PathCostSearch {
    sealed interface Next {
        record Road(int connection, UUID nextPoint) implements Next {}

        record Terminal(int terminal) implements Next {}
    }

    enum Availability { ALLOWED, BLOCKED, MISSING, INCOMPLETE }
    enum Step { COMPLETE, INCOMPLETE, AWAITING_ASSETS, LIMIT_REACHED }

    @FunctionalInterface
    interface Gate {
        Availability check(int connection, PathWork work) throws IOException;
    }

    private record Entry(UUID point, double cost) {}

    private final PathCatalogue catalogue;
    private final int labelLimit;
    private final int queueLimit;
    private final Map<UUID, Double> distance = new HashMap<>();
    private final Map<UUID, Next> next = new HashMap<>();
    private final Set<UUID> settled = new HashSet<>();
    private final PriorityQueue<Entry> queue = new PriorityQueue<>(
        Comparator.comparingDouble(Entry::cost).thenComparing(Entry::point));
    private Entry expanding;
    private List<Integer> incoming = List.of();
    private int edgeOffset;

    PathCostSearch(PathCatalogue catalogue, int labelLimit, int queueLimit) {
        this.catalogue = catalogue;
        this.labelLimit = labelLimit;
        this.queueLimit = queueLimit;
    }

    boolean seed(int id) {
        var seed = catalogue.terminals().get(id);
        return relax(seed.pointId(), seed.cost(), new Next.Terminal(id));
    }

    Step advance(PathWork work, Gate gate) throws IOException {
        while (work.available()) {
            if (expanding == null) {
                work.take();
                var candidate = queue.poll();
                if (candidate == null) return Step.COMPLETE;
                if (settled.contains(candidate.point())
                        || Double.compare(candidate.cost(), distance.get(candidate.point())) != 0) continue;
                settled.add(candidate.point());
                expanding = candidate;
                incoming = catalogue.incoming(expanding.point());
                edgeOffset = 0;
                continue;
            }

            if (edgeOffset == incoming.size()) {
                work.take();
                expanding = null;
                incoming = List.of();
                continue;
            }
            int id = incoming.get(edgeOffset);
            var arc = catalogue.connections().get(id);
            if (settled.contains(arc.fromId())) {
                work.take();
                edgeOffset++;
                continue;
            }

            int beforeGate = work.remaining();
            var availability = gate.check(id, work);
            if (work.remaining() == beforeGate) work.take();
            if (availability == Availability.MISSING) return Step.AWAITING_ASSETS;
            if (availability == Availability.INCOMPLETE) return Step.INCOMPLETE;
            edgeOffset++;
            if (availability == Availability.BLOCKED) continue;

            double candidate = expanding.cost() + arc.cost();
            if (!Double.isFinite(candidate)) throw new IOException("Road cost overflow");
            if (!relax(arc.fromId(), candidate, new Next.Road(id, arc.toId()))) return Step.LIMIT_REACHED;
        }
        return Step.INCOMPLETE;
    }

    private boolean relax(UUID point, double candidate, Next step) {
        double old = distance.getOrDefault(point, Double.POSITIVE_INFINITY);
        if (candidate >= old) return true;
        if (!Double.isFinite(old) && distance.size() == labelLimit || queue.size() == queueLimit) return false;
        distance.put(point, candidate);
        next.put(point, step);
        queue.add(new Entry(point, candidate));
        return true;
    }

    OptionalDouble settledCost(UUID point) {
        return settled.contains(point) ? OptionalDouble.of(distance.get(point)) : OptionalDouble.empty();
    }

    Next next(UUID point) {
        if (!settled.contains(point)) throw new IllegalArgumentException("Road point is not settled");
        return next.get(point);
    }

    long retainedUnits() { return 2L * distance.size() + settled.size() + queue.size(); }
}
