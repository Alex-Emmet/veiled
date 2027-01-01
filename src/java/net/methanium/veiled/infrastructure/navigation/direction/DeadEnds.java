package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToIntFunction;
import net.minecraft.world.phys.Vec3;

/** Finds places a player can drop into but not leave towards a destination. */
final class DeadEnds {
    record DeadEnd(Vec3 entry, int spots) {}

    private DeadEnds() {}

    /** Every spot that can be reached by moving forward from one of the starts. */
    static BitSet reachable(WalkGraph graph, Iterable<Integer> starts, Runnable checkpoint) {
        var reached = new BitSet(graph.size());
        var open = new IntArrayList();
        for (int start : starts) if (!reached.get(start)) {
            reached.set(start);
            open.add(start);
        }
        for (int visited = 0; !open.isEmpty(); visited++) {
            if ((visited & 4095) == 0) checkpoint.run();
            int spot = open.removeLast();
            for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                int target = graph.targets[arc];
                if (reached.get(target)) continue;
                reached.set(target);
                open.add(target);
            }
        }
        return reached;
    }

    /**
     * @param trapped spots a player can reach, but that miss a way to some destination
     * @param traffic decides which of several drops into the same place stands for it, the highest wins
     */
    static List<DeadEnd> find(WalkGraph graph, BitSet reachable, BitSet trapped, ToIntFunction<Vec3> traffic) {
        var parents = new int[graph.size()];
        for (int spot = 0; spot < parents.length; spot++) parents[spot] = spot;
        for (int spot = trapped.nextSetBit(0); spot >= 0; spot = trapped.nextSetBit(spot + 1)) {
            for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++)
                if (trapped.get(graph.targets[arc])) parents[root(parents, spot)] = root(parents, graph.targets[arc]);
        }
        var sizes = new int[graph.size()];
        for (int spot = trapped.nextSetBit(0); spot >= 0; spot = trapped.nextSetBit(spot + 1)) sizes[root(parents, spot)]++;

        var entries = new Int2IntLinkedOpenHashMap();
        var busiest = new Int2IntOpenHashMap();
        busiest.defaultReturnValue(-1);
        for (int spot = reachable.nextSetBit(0); spot >= 0; spot = reachable.nextSetBit(spot + 1)) {
            if (trapped.get(spot)) continue;
            for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                int target = graph.targets[arc];
                if (!trapped.get(target)) continue;
                int group = root(parents, target), routes = traffic.applyAsInt(graph.position(target));
                if (routes <= busiest.get(group)) continue;
                busiest.put(group, routes);
                entries.put(group, target);
            }
        }
        var found = new ArrayList<DeadEnd>();
        entries.int2IntEntrySet().forEach(entry -> found.add(new DeadEnd(graph.position(entry.getIntValue()), sizes[entry.getIntKey()])));
        found.sort(Comparator.comparingInt(DeadEnd::spots).reversed());
        return found;
    }

    private static int root(int[] parents, int spot) {
        while (parents[spot] != spot) spot = parents[spot] = parents[parents[spot]];
        return spot;
    }
}
