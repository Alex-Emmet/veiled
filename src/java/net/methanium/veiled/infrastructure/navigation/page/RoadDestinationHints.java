package net.methanium.veiled.infrastructure.navigation.page;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.map.navigation.DestinationKey;

final class RoadDestinationHints {
    private static final int MAX_ROADS = 8_192;
    private static final int MAX_APPROACHES = 8_192;
    private static final int MAX_DESTINATIONS = 64;

    private record Incoming(UUID from, double cost, long passage, long page) {}

    private final Map<UUID, List<Incoming>> incoming = new HashMap<>();
    private final Map<DestinationKey, List<RoadIndex.DestinationHint>> approaches = new HashMap<>();
    private int points, roads, terminals;
    private final boolean paged;
    private boolean enabled = true;

    RoadDestinationHints(boolean paged) {
        this.paged = paged;
    }

    void point() {
        if (enabled && ++points > (paged ? MAX_ROADS : RoadIndex.MAX_DESTINATION_HINTS)) disable();
    }

    void road(RoadIndex.Descriptor route, long page) {
        if (!enabled) return;
        if (++roads > MAX_ROADS) {
            disable();
            return;
        }
        incoming.computeIfAbsent(route.toId(), ignored -> new ArrayList<>())
            .add(new Incoming(route.fromId(), route.cost(), route.id(), page));
    }

    void approach(RoadIndex.Descriptor route) {
        if (!enabled) return;
        if (++terminals > MAX_APPROACHES
                || approaches.size() == MAX_DESTINATIONS && !approaches.containsKey(route.destination())) {
            disable();
            return;
        }
        approaches.computeIfAbsent(route.destination(), ignored -> new ArrayList<>())
            .add(new RoadIndex.DestinationHint(route.fromId(), route.cost(), route.id(), true, null, -1));
    }

    Iterable<DestinationKey> destinations() { return approaches.keySet(); }

    List<RoadIndex.Policy> policy(DestinationKey destination, Runnable checkpoint) {
        var hints = forDestination(destination, checkpoint);
        if (hints.isEmpty()) return List.of();

        int pages = Math.ceilDiv(points, RoadIndex.RECORDS_PER_PAGE);
        var buckets = new ArrayList<List<RoadIndex.DestinationHint>>(pages);
        for (int page = 0; page < pages; page++) buckets.add(new ArrayList<>());
        for (var hint : hints) {
            checkpoint.run();
            var bucket = buckets.get((int) RoadIndex.policyPage(hint.point(), pages));
            if (bucket.size() == RoadIndex.POLICY_RECORDS_PER_PAGE) return List.of();
            bucket.add(hint);
        }
        return buckets.stream().map(bucket -> new RoadIndex.Policy(pages, bucket)).toList();
    }

    List<RoadIndex.DestinationHint> forDestination(DestinationKey destination, Runnable checkpoint) {
        var seeds = approaches.get(destination);
        if (seeds == null) return List.of();

        var best = new HashMap<UUID, RoadIndex.DestinationHint>();
        var directApproaches = new HashSet<UUID>();
        var frontier = new PriorityQueue<>(Comparator.comparingDouble(RoadIndex.DestinationHint::cost)
            .thenComparing(RoadIndex.DestinationHint::point));
        for (var seed : seeds) {
            directApproaches.add(seed.point());
            offer(seed, best, frontier);
        }
        while (!frontier.isEmpty()) {
            checkpoint.run();
            var current = frontier.remove();
            if (best.get(current.point()) != current) continue;
            for (var road : incoming.getOrDefault(current.point(), List.of())) {
                offer(new RoadIndex.DestinationHint(road.from(), current.cost() + road.cost(), road.passage(),
                    directApproaches.contains(road.from()), current.point(), road.page()), best, frontier);
            }
        }
        return best.values().stream().sorted(Comparator.comparing(RoadIndex.DestinationHint::point)).toList();
    }

    private static void offer(RoadIndex.DestinationHint next, Map<UUID, RoadIndex.DestinationHint> best,
            PriorityQueue<RoadIndex.DestinationHint> frontier) {
        var previous = best.get(next.point());
        if (previous == null || previous.cost() > next.cost()
                || previous.cost() == next.cost() && previous.nextPassage() > next.nextPassage()) {
            best.put(next.point(), next);
            frontier.add(next);
        }
    }

    private void disable() {
        enabled = false;
        incoming.clear();
        approaches.clear();
    }
}
