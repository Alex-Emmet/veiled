package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.Vec3;

/** Lays the authored links onto the walkable spots and makes travelling along them cheaper. */
public final class RoadNetwork {
    /** Cost of one block along a link, relative to one block of open ground. */
    public static final double NORMAL_COST = .6;
    public static final double PREFERRED_COST = .4;
    public static final double STRONG_COST = .25;
    /** Walking against a one-way link stays possible, but open ground is cheaper. */
    public static final double AGAINST_COST = 1.5;
    /** Beside the middle of a link the saving is slightly smaller, so routes settle on the link itself. */
    private static final double SIDE_COST = 1.15;
    private static final int SIDE_STEPS = 2;
    private static final double SNAP_DISTANCE = 1.1;
    private static final double SNAP_HEIGHT = 1.01;
    /** How far a link may leave its straight line to follow the ground, and what each block of that costs. */
    private static final double SEARCH_WIDTH = 16;
    private static final double DEVIATION_COST = .5;
    private static final int TANGENT_SPOTS = 2;

    /** One direction of a link, or an approved approach when the link is null. */
    public record Road(PathLink link, UUID from, UUID destination, DestinationKey destinationKey, List<Vec3> positions,
        List<TraversalType> traversals) {}

    private final WalkGraph graph;
    private final int[] houses;
    private final Runnable checkpoint;
    private final double[] factors;
    private final boolean[] road;
    private final List<Road> roads = new ArrayList<>();

    public RoadNetwork(WalkGraph graph, int[] houses, Runnable checkpoint) {
        this.graph = graph;
        this.houses = houses;
        this.checkpoint = checkpoint;
        factors = new double[graph.arcs()];
        road = new boolean[graph.size()];
    }

    public static double cost(PathLink.Preference preference) {
        return switch (preference) {
            case NORMAL -> NORMAL_COST;
            case PREFERRED -> PREFERRED_COST;
            case STRONG -> STRONG_COST;
        };
    }

    /** The spot an authored position stands on, or -1. */
    public int spotAt(Vec3 position) {
        int centerX = (int) Math.rint(position.x * 2), centerZ = (int) Math.rint(position.z * 2), closest = -1;
        double nearest = Double.POSITIVE_INFINITY;
        for (int x = centerX - 2; x <= centerX + 2; x++) for (int z = centerZ - 2; z <= centerZ + 2; z++) {
            for (int spot = graph.firstAt(x, z); spot >= 0 && spot < graph.size() && graph.cellX[spot] == x && graph.cellZ[spot] == z; spot++) {
                var offset = graph.position(spot).subtract(position);
                if (graph.ladders[spot] || offset.horizontalDistance() > SNAP_DISTANCE || Math.abs(offset.y) > SNAP_HEIGHT) continue;
                double distance = offset.lengthSqr();
                if (distance >= nearest) continue;
                nearest = distance;
                closest = spot;
            }
        }
        return closest;
    }

    /** Adds every direction the link allows. Returns false if the ground does not connect both ends that way. */
    public boolean add(PathLink link, Vec3 from, Vec3 to) {
        int start = spotAt(from), end = spotAt(to);
        if (start < 0 || end < 0) return false;
        var forward = search(start, end);
        if (forward == null) return false;
        double cost = cost(link.preference());
        boolean both = link.direction() == PathLink.Direction.BOTH;
        apply(forward, cost, both ? cost : AGAINST_COST);
        roads.add(road(link, link.fromId(), null, null, from, to, forward));
        if (!both) return true;

        var backward = search(end, start);
        if (backward == null) return false;
        apply(backward, cost, cost);
        roads.add(road(link, link.toId(), null, null, to, from, backward));
        return true;
    }

    /** Makes the way from an approved point into its destination a preferred road. */
    public boolean approach(UUID point, UUID destination, DestinationKey key, Vec3 from, int end) {
        int start = spotAt(from);
        var arcs = start < 0 ? null : search(start, end);
        if (arcs == null) return false;
        apply(arcs, PREFERRED_COST, AGAINST_COST);
        roads.add(road(null, point, destination, key, from, graph.position(end), arcs));
        return true;
    }

    private Road road(PathLink link, UUID from, UUID destination, DestinationKey key, Vec3 start, Vec3 end, int[] arcs) {
        var positions = new ArrayList<Vec3>(List.of(start));
        var traversals = new ArrayList<TraversalType>();
        for (int index = 0; index < arcs.length; index++) {
            positions.add(index == arcs.length - 1 ? end : graph.position(graph.targets[arcs[index]]));
            traversals.add(graph.traversal(arcs[index]));
        }
        if (arcs.length == 0) {
            positions.add(end);
            traversals.add(TraversalType.WALK);
        }
        return new Road(link, from, destination, key, positions, traversals);
    }

    /** The connections of the best way over the ground that stays near the straight line, or null. */
    private int[] search(int start, int end) {
        var from = graph.position(start);
        var line = graph.position(end).subtract(from);
        record Candidate(int spot, long cost) {}
        var costs = new Int2LongOpenHashMap();
        costs.defaultReturnValue(Long.MAX_VALUE);
        var arrivals = new Int2IntOpenHashMap();
        arrivals.defaultReturnValue(-1);
        var sources = new Int2IntOpenHashMap();
        var frontier = new PriorityQueue<>(Comparator.comparingLong(Candidate::cost).thenComparingInt(Candidate::spot));
        costs.put(start, 0);
        frontier.add(new Candidate(start, 0));
        for (int settled = 0; !frontier.isEmpty(); settled++) {
            if ((settled & 1023) == 0) checkpoint.run();
            var entry = frontier.remove();
            int spot = entry.spot();
            long cost = entry.cost();
            if (cost != costs.get(spot)) continue;
            if (spot == end) break;
            for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                int target = graph.targets[arc];
                double deviation = deviation(from, line, graph.position(target));
                if (deviation > SEARCH_WIDTH) continue;
                boolean enters = houses[target] != 0 && houses[target] != houses[spot] && houses[target] != houses[end];
                long next = cost + (long) Math.ceil(graph.lengths[arc] * (1 + DEVIATION_COST * deviation))
                    + (enters ? DirectionSearch.HOUSE_ENTRY_BLOCKS * WalkGraph.COST_SCALE : 0);
                if (next >= costs.get(target)) continue;
                costs.put(target, next);
                arrivals.put(target, arc);
                sources.put(target, spot);
                frontier.add(new Candidate(target, next));
            }
        }
        if (start != end && arrivals.get(end) < 0) return null;
        var arcs = new ArrayList<Integer>();
        for (int spot = end; spot != start; spot = sources.get(spot)) arcs.add(arrivals.get(spot));
        return arcs.reversed().stream().mapToInt(Integer::intValue).toArray();
    }

    private static double deviation(Vec3 from, Vec3 line, Vec3 point) {
        var flat = line.horizontal();
        var offset = point.subtract(from);
        double along = flat.lengthSqr() < 1e-9 ? 0 : Math.clamp(offset.dot(flat) / flat.lengthSqr(), 0, 1);
        return offset.horizontal().distanceTo(flat.scale(along));
    }

    private void apply(int[] arcs, double along, double against) {
        if (arcs.length == 0) return;
        var middle = new int[arcs.length + 1];
        for (int index = 0; index < arcs.length; index++) middle[index + 1] = graph.targets[arcs[index]];
        middle[0] = source(arcs[0]);
        var nearest = new Int2IntOpenHashMap();
        nearest.defaultReturnValue(-1);
        for (int index = 0; index < middle.length; index++) nearest.putIfAbsent(middle[index], index);
        for (int index = 0; index < arcs.length; index++) {
            factor(arcs[index], along);
            for (int arc = graph.firstArc[middle[index + 1]]; arc < graph.firstArc[middle[index + 1] + 1]; arc++)
                if (graph.targets[arc] == middle[index]) factor(arc, against);
        }

        var edge = Arrays.copyOf(middle, middle.length);
        for (int step = 0; step < SIDE_STEPS; step++) {
            var next = new ArrayList<Integer>();
            for (int spot : edge) {
                for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                    if ((graph.codes[arc] & 255) >= WalkGraph.STEP_COUNT) continue;
                    if (nearest.putIfAbsent(graph.targets[arc], nearest.get(spot)) < 0) next.add(graph.targets[arc]);
                }
            }
            edge = next.stream().mapToInt(Integer::intValue).toArray();
        }
        for (var entry : nearest.int2IntEntrySet()) {
            int spot = entry.getIntKey(), index = entry.getIntValue();
            road[spot] = true;
            var tangent = graph.position(middle[Math.min(middle.length - 1, index + TANGENT_SPOTS)])
                .subtract(graph.position(middle[Math.max(0, index - TANGENT_SPOTS)])).horizontal().normalize();
            for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                if ((graph.codes[arc] & 255) >= WalkGraph.STEP_COUNT || !nearest.containsKey(graph.targets[arc])) continue;
                double direction = graph.position(graph.targets[arc]).subtract(graph.position(spot)).horizontal().normalize().dot(tangent);
                if (Math.abs(direction) >= .5) factor(arc, (direction > 0 ? along : against) * SIDE_COST);
            }
        }
    }

    private int source(int arc) {
        int found = Arrays.binarySearch(graph.firstArc, arc);
        if (found < 0) return -found - 2;
        // Spots without connections share their first arc with the spot after them.
        while (graph.firstArc[found + 1] == arc) found++;
        return found;
    }

    /** Where links overlap the cheapest one wins, so a one-way link never makes a two-way link worse. */
    private void factor(int arc, double factor) {
        if (factors[arc] == 0 || factor < factors[arc]) factors[arc] = factor;
    }

    public int[] costs() {
        var result = new int[graph.arcs()];
        for (int arc = 0; arc < result.length; arc++)
            result[arc] = factors[arc] == 0 ? graph.lengths[arc] : Math.max(1, (int) Math.rint(graph.lengths[arc] * factors[arc]));
        return result;
    }

    boolean road(int spot) { return road[spot]; }

    public List<Road> roads() { return List.copyOf(roads); }
}
