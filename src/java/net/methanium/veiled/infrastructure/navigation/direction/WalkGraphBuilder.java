package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntConsumer;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/** Numbers the spots, then collects connections. Threads may fill different spots at the same time. */
public final class WalkGraphBuilder {
    /** Codes from this value on select a spot's other connections in order. */
    static final int OTHER_CODES = WalkGraph.STEP_COUNT;
    static final int MAX_OTHER_ARCS = 240 - OTHER_CODES;

    private record Spot(int x, int z, int height, boolean ladder) {}

    public static final class Spots {
        private final List<Spot> values = new ArrayList<>();

        public void add(Vec3 point, boolean ladder) {
            values.add(new Spot((int) Math.rint(point.x * 2), (int) Math.rint(point.z * 2),
                (int) Math.rint(point.y * WalkGraph.HEIGHT_SCALE), ladder));
        }
    }

    private record Arc(int code, int target, TraversalType traversal, int length) {}

    public static final class Arcs {
        private final List<Arc> values = new ArrayList<>(WalkGraph.STEP_COUNT);

        public void step(int step, int target, double length) {
            values.add(new Arc(step, target, TraversalType.WALK, units(length)));
        }

        public void other(int target, TraversalType traversal, double length) {
            values.add(new Arc(OTHER_CODES, target, traversal, units(length)));
        }

        private static int units(double length) { return Math.max(1, (int) Math.rint(length * WalkGraph.COST_SCALE)); }
    }

    private final int[] cellX, cellZ, heights;
    private final boolean[] ladders;
    private final Long2IntOpenHashMap columns;
    private final Long2ObjectOpenHashMap<IntArrayList> chunks = new Long2ObjectOpenHashMap<>();
    private final Arcs[] arcs;

    public WalkGraphBuilder(List<Spots> chunks) {
        var spots = chunks.stream().flatMap(chunk -> chunk.values.stream())
            .sorted(Comparator.comparingInt((Spot spot) -> Math.floorDiv(spot.x(), WalkGraph.REGION_CELLS))
                .thenComparingInt(spot -> Math.floorDiv(spot.z(), WalkGraph.REGION_CELLS))
                .thenComparingInt(Spot::x).thenComparingInt(Spot::z).thenComparingInt(Spot::height).thenComparing(Spot::ladder))
            .toArray(Spot[]::new);
        cellX = new int[spots.length];
        cellZ = new int[spots.length];
        heights = new int[spots.length];
        ladders = new boolean[spots.length];
        arcs = new Arcs[spots.length];
        for (int index = 0; index < spots.length; index++) {
            var spot = spots[index];
            cellX[index] = spot.x();
            cellZ[index] = spot.z();
            heights[index] = spot.height();
            ladders[index] = spot.ladder();
            this.chunks.computeIfAbsent(ChunkPos.pack(Math.floorDiv(spot.x(), 32), Math.floorDiv(spot.z(), 32)),
                ignored -> new IntArrayList()).add(index);
        }
        columns = WalkGraph.columns(cellX, cellZ);
    }

    public void forEachIn(long chunk, IntConsumer visit) {
        var spots = chunks.get(chunk);
        if (spots != null) spots.forEach(visit);
    }

    public Vec3 position(int spot) {
        return new Vec3(cellX[spot] / 2.0, heights[spot] / (double) WalkGraph.HEIGHT_SCALE, cellZ[spot] / 2.0);
    }

    public boolean ladder(int spot) { return ladders[spot]; }

    public Arcs arcsOf(int spot) { return arcs[spot] = new Arcs(); }

    /** The closest ground spot one step away that walking could reach, or -1. */
    public int neighbor(int spot, int step) { return WalkGraph.neighbor(columns, cellX, cellZ, heights, ladders, spot, step); }

    public int[] column(int spot, int step, int count) {
        return columnAt(spot, WalkGraph.STEPS[step][0] * count, WalkGraph.STEPS[step][1] * count);
    }

    public int[] columnAt(int spot, int dx, int dz) {
        int x = cellX[spot] + dx, z = cellZ[spot] + dz;
        int first = columns.get(WalkGraph.columnKey(x, z));
        if (first < 0) return new int[0];
        int end = first;
        while (end < cellX.length && cellX[end] == x && cellZ[end] == z) end++;
        var result = new int[end - first];
        for (int index = 0; index < result.length; index++) result[index] = first + index;
        return result;
    }

    public WalkGraph finish() {
        var first = new int[arcs.length + 1];
        for (int spot = 0; spot < arcs.length; spot++) first[spot + 1] = first[spot] + arcs[spot].values.size();
        int count = first[arcs.length];
        var targets = new int[count];
        var lengths = new int[count];
        var traversals = new byte[count];
        var codes = new byte[count];
        for (int spot = 0; spot < arcs.length; spot++) {
            int source = spot;
            var values = arcs[spot].values;
            values.sort(Comparator.comparingInt(Arc::code).thenComparing(Arc::traversal)
                .thenComparingInt(arc -> cellX[arc.target()] - cellX[source])
                .thenComparingInt(arc -> cellZ[arc.target()] - cellZ[source])
                .thenComparingInt(arc -> heights[arc.target()]));
            int other = OTHER_CODES;
            for (int index = 0; index < values.size(); index++) {
                var arc = values.get(index);
                int slot = first[spot] + index;
                targets[slot] = arc.target();
                lengths[slot] = arc.length();
                traversals[slot] = (byte) arc.traversal().id();
                codes[slot] = (byte) (arc.code() < OTHER_CODES ? arc.code() : other++);
            }
            if (other - OTHER_CODES > MAX_OTHER_ARCS) throw new IllegalStateException("Too many connections at " + position(spot));
            arcs[spot] = null;
        }
        return new WalkGraph(cellX, cellZ, heights, ladders, first, targets, lengths, traversals, codes);
    }
}
