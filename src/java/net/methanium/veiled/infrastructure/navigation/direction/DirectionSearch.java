package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.longs.LongHeapIndirectPriorityQueue;
import java.util.Arrays;
import java.util.BitSet;

/** Searches backwards from one destination, following every connection against its direction. */
public final class DirectionSearch {
    /** Entering a house room that is not the destination costs as much as this many blocks of walking. */
    public static final int HOUSE_ENTRY_BLOCKS = 200;
    public static final byte GOAL = (byte) 254;
    public static final byte UNREACHABLE = (byte) 255;
    private static final long UNKNOWN = Long.MAX_VALUE;

    private final WalkGraph graph;
    private final int[] costs, houses;
    private final int[] firstIncoming, sources, arcs;

    /**
     * @param costs weighted cost of each connection, always positive
     * @param houses house room of each spot, or 0 outside every house
     */
    public DirectionSearch(WalkGraph graph, int[] costs, int[] houses) {
        this.graph = graph;
        this.costs = costs;
        this.houses = houses;
        firstIncoming = new int[graph.size() + 1];
        for (int target : graph.targets) firstIncoming[target + 1]++;
        for (int spot = 0; spot < graph.size(); spot++) firstIncoming[spot + 1] += firstIncoming[spot];
        sources = new int[graph.arcs()];
        arcs = new int[graph.arcs()];
        var next = Arrays.copyOf(firstIncoming, graph.size());
        for (int source = 0; source < graph.size(); source++) {
            for (int arc = graph.firstArc[source]; arc < graph.firstArc[source + 1]; arc++) {
                int slot = next[graph.targets[arc]]++;
                sources[slot] = source;
                arcs[slot] = arc;
            }
        }
    }

    public record Goal(int spot, int cost) {}

    /** Cost from every spot to the closest goal. Unreachable spots keep {@link #UNKNOWN}. */
    private long[] distances(Iterable<Goal> goals, int destinationHouse, BitSet closed, Runnable checkpoint) {
        var distances = new long[graph.size()];
        Arrays.fill(distances, UNKNOWN);
        var frontier = new LongHeapIndirectPriorityQueue(distances);
        for (var goal : goals) {
            if (goal.cost() >= distances[goal.spot()]) continue;
            boolean queued = distances[goal.spot()] != UNKNOWN;
            distances[goal.spot()] = goal.cost();
            if (queued) frontier.changed(goal.spot());
            else frontier.enqueue(goal.spot());
        }
        for (int settled = 0; !frontier.isEmpty(); settled++) {
            if ((settled & 4095) == 0) checkpoint.run();
            int spot = frontier.dequeue();
            long distance = distances[spot];
            for (int slot = firstIncoming[spot]; slot < firstIncoming[spot + 1]; slot++) {
                int source = sources[slot];
                if (closed != null && closed.get(arcs[slot])) continue;
                long cost = distance + cost(source, arcs[slot], destinationHouse);
                long previous = distances[source];
                if (cost >= previous) continue;
                distances[source] = cost;
                if (previous == UNKNOWN) frontier.enqueue(source);
                else frontier.changed(source);
            }
        }
        return distances;
    }

    private int cost(int source, int arc, int destinationHouse) {
        int entered = houses[graph.targets[arc]];
        boolean charged = entered != 0 && entered != destinationHouse && entered != houses[source];
        return charged ? costs[arc] + HOUSE_ENTRY_BLOCKS * WalkGraph.COST_SCALE : costs[arc];
    }

    /**
     * One code per spot. Equal routes resolve to the lowest code, independent of search order.
     *
     * @param closed connections a player cannot take on the way to this destination, or null
     */
    public byte[] directions(Iterable<Goal> goals, int destinationHouse, BitSet closed, Runnable checkpoint) {
        var distances = distances(goals, destinationHouse, closed, checkpoint);
        var result = new byte[graph.size()];
        Arrays.fill(result, UNREACHABLE);
        for (int spot = 0; spot < result.length; spot++) {
            if ((spot & 4095) == 0) checkpoint.run();
            long distance = distances[spot];
            if (distance == UNKNOWN) continue;
            for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                long remaining = distances[graph.targets[arc]];
                if (closed != null && closed.get(arc)) continue;
                if (remaining < distance && remaining + cost(spot, arc, destinationHouse) == distance) {
                    result[spot] = graph.codes[arc];
                    break;
                }
            }
        }
        // A goal may lie closer to another goal, which its own direction then leads to.
        for (var goal : goals) if (distances[goal.spot()] == goal.cost()) result[goal.spot()] = GOAL;
        return result;
    }
}
