package net.methanium.veiled.infrastructure.navigation.direction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.BiPredicate;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField.Connection;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField.Spot;
import net.methanium.veiled.spatial.navigation.TraversalType;

/** A small search around a new obstacle. It follows connections forwards only, so it never climbs a one-way drop. */
final class LocalDetour {
    enum State { SEARCHING, FOUND, FAILED }

    private static final int MAXIMUM_SPOTS = 4096;

    private record Key(long region, int index) {
        static Key of(Spot spot) { return new Key(spot.region(), spot.index()); }
    }

    private static final class Node {
        final Spot spot;
        Node parent;
        TraversalType traversal;
        double cost = Double.POSITIVE_INFINITY;
        boolean closed;

        Node(Spot spot) { this.spot = spot; }
    }

    /** @param rejoin where the route continues from this spot, or -1 while the search only passes it */
    private record Candidate(Node node, double total, int rejoin) {}

    private final WalkField field;
    private final RouteTrace route;
    private final int start;
    private final BiPredicate<Spot, Connection> clear;
    private final HashMap<Key, Integer> goals = new HashMap<>();
    private final double[] remaining;
    private final HashMap<Key, Node> nodes = new HashMap<>();
    private final PriorityQueue<Candidate> open = new PriorityQueue<>(java.util.Comparator.comparingDouble(Candidate::total));
    private int expanded;
    private State state = State.SEARCHING;
    private RouteTrace result;

    /** Searches from one spot of a route to any of its spots after the blocked connection. */
    LocalDetour(WalkField field, RouteTrace route, int start, int blocked, BiPredicate<Spot, Connection> clear) {
        this.field = field;
        this.route = route;
        this.start = start;
        this.clear = clear;
        var spots = route.spots();
        remaining = new double[spots.size()];
        for (int index = spots.size() - 2; index > blocked; index--)
            remaining[index] = remaining[index + 1] + distance(spots.get(index), spots.get(index + 1));
        for (int index = blocked + 1; index < spots.size(); index++) goals.put(Key.of(spots.get(index)), index);

        var origin = new Node(spots.get(start));
        origin.cost = 0;
        nodes.put(Key.of(origin.spot), origin);
        open.add(new Candidate(origin, 0, -1));
    }

    State state() { return state; }
    int start() { return start; }
    /** The route with the detour in place of the blocked part. */
    RouteTrace result() { return result; }

    void advance(int expansions) {
        while (state == State.SEARCHING && expansions-- > 0) {
            var candidate = open.poll();
            if (candidate == null) {
                state = State.FAILED;
                return;
            }
            var node = candidate.node();
            if (candidate.rejoin() >= 0) {
                result = join(node, candidate.rejoin());
                state = State.FOUND;
                return;
            }
            if (node.closed) continue;
            if (expanded == MAXIMUM_SPOTS) {
                state = State.FAILED;
                return;
            }
            node.closed = true;
            expanded++;
            var goal = goals.get(Key.of(node.spot));
            if (goal != null) open.add(new Candidate(node, node.cost + remaining[goal], goal));
            field.connections(node.spot, connection -> relax(node, connection));
        }
    }

    private void relax(Node from, Connection connection) {
        var spot = connection.target();
        var node = nodes.computeIfAbsent(Key.of(spot), ignored -> new Node(spot));
        double cost = from.cost + distance(from.spot, spot) + (spot.house() && !from.spot.house() ? DirectionSearch.HOUSE_ENTRY_BLOCKS : 0);
        if (node.closed || cost >= node.cost || !clear.test(from.spot, connection)) return;
        node.cost = cost;
        node.parent = from;
        node.traversal = connection.traversal();
        open.add(new Candidate(node, cost + distance(spot, route.spots().getLast()), -1));
    }

    private static double distance(Spot from, Spot to) { return from.position().distanceTo(to.position()); }

    private RouteTrace join(Node end, int rejoin) {
        var spots = new ArrayList<Spot>();
        var traversals = new ArrayList<TraversalType>();
        for (var node = end; node.parent != null; node = node.parent) {
            spots.addFirst(node.spot);
            traversals.addFirst(node.traversal);
        }
        spots.addAll(0, route.spots().subList(0, start + 1));
        traversals.addAll(0, route.traversals().subList(0, start));
        spots.addAll(route.spots().subList(rejoin + 1, route.spots().size()));
        traversals.addAll(route.traversals().subList(rejoin, route.traversals().size()));
        return new RouteTrace(List.copyOf(spots), List.copyOf(traversals), route.end());
    }
}
