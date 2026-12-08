package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.ToDoubleFunction;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalRoutingHierarchy.Cell;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.world.phys.Vec3;

final class PhysicalRoutingLandmarks {
    private static final int MAX_NODES = 8_192;
    private static final int MAX_EDGES = 65_536;
    private static final int MAX_CELL_WIDTH = 16;
    private static final int POTENTIALS = 4;
    private static final int RANGE_VALUES = 2 * POTENTIALS;
    private static final int CELL_BYTES = 3 * Integer.BYTES + RANGE_VALUES * Character.BYTES;
    private static final char MISSING = Character.MAX_VALUE;
    private static final double STEP = .25;
    private static final double MAX_DISTANCE = (MISSING - 1) * STEP;
    private static final double ROUNDING_MARGIN = MAX_NODES * Math.ulp(MAX_DISTANCE) * 2;

    private final int horizontal;
    private final Map<Cell, char[]> ranges;

    private PhysicalRoutingLandmarks(int horizontal, Map<Cell, char[]> ranges) {
        this.horizontal = horizontal;
        this.ranges = ranges;
    }

    ToDoubleFunction<Vec3> to(PositionTarget target, ToDoubleFunction<Cell> coarseBound, int coarseHorizontal, int coarseVertical) {
        double height = NavigationPageId.BLOCKS_PER_SIDE;
        double width = horizontal * height;
        int[] goal = new int[POTENTIALS];
        Arrays.fill(goal, MISSING);
        for (var entry : ranges.entrySet()) {
            if (!entry.getKey().intersects(target, width, height)) continue;
            var range = entry.getValue();
            for (int i = 0; i < goal.length; i++) {
                char min = range[2 * i];
                goal[i] = min == MISSING ? -1 : Math.min(goal[i], min);
            }
        }

        var estimates = new HashMap<Cell, Double>();
        boolean sameOrFiner = horizontal <= coarseHorizontal;
        for (var entry : ranges.entrySet()) {
            var range = entry.getValue();
            int bound = 0;
            for (int i = 0; i < goal.length; i++) {
                int limit = goal[i];
                char max = range[2 * i + 1];
                if (limit >= 0 && limit < MISSING && max != MISSING) bound = Math.max(bound, limit - max);
            }
            var cell = entry.getKey();
            double estimate = sameOrFiner ? Math.max(bound * STEP, coarseBound.applyAsDouble(new Cell(
                Math.floorDiv(cell.x(), coarseHorizontal / horizontal), Math.floorDiv(cell.y(), coarseVertical),
                Math.floorDiv(cell.z(), coarseHorizontal / horizontal)))) : bound * STEP;
            estimates.put(cell, estimate);
        }
        return point -> {
            var estimate = estimates.get(PhysicalRoutingHierarchy.cell(point, width, height));
            if (sameOrFiner && estimate != null) return estimate;

            var coarse = PhysicalRoutingHierarchy.cell(point, coarseHorizontal * height, coarseVertical * height);
            double fallback = coarseBound.applyAsDouble(coarse);
            return estimate == null ? fallback : Math.max(fallback, estimate);
        };
    }

    void encode(ByteBuffer output) {
        output.putInt(horizontal).putInt(ranges.size());
        for (var entry : ranges.entrySet()) {
            var cell = entry.getKey();
            output.putInt(cell.x()).putInt(cell.y()).putInt(cell.z());
            for (char value : entry.getValue()) output.putChar(value);
        }
    }

    static PhysicalRoutingLandmarks decode(ByteBuffer input) throws IOException {
        if (input.remaining() < 2 * Integer.BYTES)
            throw new InvalidNavigationArtifactException("Incomplete physical landmark header");
        int horizontal = input.getInt();
        int count = input.getInt();
        if (horizontal < 1 || horizontal > MAX_CELL_WIDTH || Integer.bitCount(horizontal) != 1
                || count <= 0 || count > input.remaining() / CELL_BYTES)
            throw new InvalidNavigationArtifactException("Invalid physical landmark dimensions");

        var ranges = new LinkedHashMap<Cell, char[]>();
        for (int i = 0; i < count; i++) {
            var cell = new Cell(input.getInt(), input.getInt(), input.getInt());
            var range = new char[RANGE_VALUES];
            for (int j = 0; j < RANGE_VALUES; j += 2) {
                char min = input.getChar(), max = input.getChar();
                if (max < min || max == MISSING && min != MISSING)
                    throw new InvalidNavigationArtifactException("Invalid physical landmark interval");
                range[j] = min;
                range[j + 1] = max;
            }
            if (ranges.putIfAbsent(cell, range) != null)
                throw new InvalidNavigationArtifactException("Duplicate physical landmark cell");
        }
        return new PhysicalRoutingLandmarks(horizontal, ranges);
    }

    static final class Builder {
        private record Edge(int node, double cost) {}
        private record Vertex(NavigationPageId page, List<Edge> outgoing, List<Edge> incoming) {}
        private record Visit(int node, double cost) {}

        private final Runnable checkpoint;
        private final Map<NavigationNodeRef, Integer> ids = new HashMap<>();
        private final List<Vertex> vertices = new ArrayList<>();
        private int edges;
        private boolean limited;

        Builder(Runnable checkpoint) { this.checkpoint = checkpoint; }

        void accept(ShardedNavigationPage page) {
            if (limited) return;
            var key = page.key();
            if (page instanceof ShardedNavigationPage.Nodes nodes) {
                for (int i = 0; i < nodes.size() && !limited; i++)
                    add(new NavigationNodeRef(key.coordinate(), key.shard(), i));
            } else if (page instanceof ShardedNavigationPage.Outgoing outgoing) {
                int from = add(new NavigationNodeRef(key.coordinate(), key.shard(), key.localNode()));
                for (var arc : outgoing.entries()) {
                    if (limited) return;
                    int to = add(arc.target());
                    if (limited || ++edges > MAX_EDGES) {
                        discard();
                        return;
                    }
                    vertices.get(from).outgoing().add(new Edge(to, arc.cost()));
                    vertices.get(to).incoming().add(new Edge(from, arc.cost()));
                }
            }
        }

        private int add(NavigationNodeRef ref) {
            var known = ids.get(ref);
            if (known != null) return known;
            if (vertices.size() == MAX_NODES) {
                discard();
                return -1;
            }
            int index = vertices.size();
            ids.put(ref, index);
            vertices.add(new Vertex(ref.page(), new ArrayList<>(), new ArrayList<>()));
            return index;
        }

        private void discard() {
            limited = true;
            ids.clear();
            vertices.clear();
        }

        PhysicalRoutingLandmarks finish(int availableBytes) {
            int capacity = (availableBytes - 2 * Integer.BYTES) / CELL_BYTES;
            if (limited || vertices.size() < 2 || capacity < 2) return null;
            int horizontal = 1;
            Map<Cell, char[]> ranges;
            while (true) {
                ranges = new LinkedHashMap<Cell, char[]>();
                for (var vertex : vertices) ranges.putIfAbsent(PhysicalRoutingHierarchy.cell(vertex.page(), horizontal, 1), null);
                if (ranges.size() <= capacity) break;
                if (horizontal == MAX_CELL_WIDTH) return null;
                horizontal *= 2;
            }
            if (ranges.size() < 2) return null;
            ranges.replaceAll((cell, ignored) -> {
                var values = new char[RANGE_VALUES];
                for (int i = 0; i < RANGE_VALUES; i += 2) values[i] = MISSING;
                return values;
            });

            var fromFirst = distances(0, false);
            var toFirst = distances(0, true);
            int second = farthest(fromFirst, toFirst);
            var fromSecond = distances(second, false);
            var toSecond = distances(second, true);
            for (int i = 0; i < vertices.size(); i++) {
                var cell = PhysicalRoutingHierarchy.cell(vertices.get(i).page(), horizontal, 1);
                var range = ranges.get(cell);
                record(range, 0, fromFirst[i]);
                record(range, 2, MAX_DISTANCE - toFirst[i]);
                record(range, 4, fromSecond[i]);
                record(range, 6, MAX_DISTANCE - toSecond[i]);
            }
            return new PhysicalRoutingLandmarks(horizontal, ranges);
        }

        private static int farthest(double[] outgoing, double[] incoming) {
            int farthest = 0;
            double longest = 0;
            for (int i = 0; i < outgoing.length; i++) {
                double forward = Double.isFinite(outgoing[i]) ? outgoing[i] : 0;
                double reverse = Double.isFinite(incoming[i]) ? incoming[i] : 0;
                double distance = Math.max(forward, reverse);
                if (distance > longest) {
                    longest = distance;
                    farthest = i;
                }
            }
            return farthest;
        }

        private static void record(char[] range, int index, double potential) {
            if (range[index + 1] == MISSING) return;
            if (!Double.isFinite(potential)) {
                range[index] = MISSING;
                range[index + 1] = MISSING;
                return;
            }
            char min = (char) Math.max(0, Math.floor((potential - ROUNDING_MARGIN) / STEP));
            char max = (char) Math.min(MISSING - 1, Math.ceil((potential + ROUNDING_MARGIN) / STEP));
            if (range[index] > min) range[index] = min;
            if (range[index + 1] < max) range[index + 1] = max;
        }

        private double[] distances(int start, boolean reverse) {
            double[] distance = new double[vertices.size()];
            Arrays.fill(distance, Double.POSITIVE_INFINITY);
            var queue = new PriorityQueue<Visit>(Comparator.comparingDouble(Visit::cost));
            distance[start] = 0;
            queue.add(new Visit(start, 0));
            while (!queue.isEmpty()) {
                checkpoint.run();
                var next = queue.remove();
                if (next.cost() != distance[next.node()]) continue;
                var vertex = vertices.get(next.node());
                for (var edge : reverse ? vertex.incoming() : vertex.outgoing()) {
                    double cost = next.cost() + edge.cost();
                    if (cost > MAX_DISTANCE || cost >= distance[edge.node()]) continue;
                    distance[edge.node()] = cost;
                    queue.add(new Visit(edge.node(), cost));
                }
            }
            return distance;
        }
    }
}
