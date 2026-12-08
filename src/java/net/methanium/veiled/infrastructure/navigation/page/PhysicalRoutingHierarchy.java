package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import net.methanium.veiled.spatial.navigation.format.NavigationArtifactHeader;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.world.phys.Vec3;

public final class PhysicalRoutingHierarchy {
    public static final int BYTES = NavigationArtifactHeader.HIERARCHY_BYTES;
    private static final int MAX_CELLS = 128;
    private static final int MAX_ARCS = 159;
    record Cell(int x, int y, int z) {
        boolean intersects(PositionTarget target, double width, double height) {
            double minX = x * width;
            double minY = y * height;
            double minZ = z * width;
            double dx = Math.max(Math.max(minX - target.anchor().x(), target.anchor().x() - minX - width), 0);
            double dz = Math.max(Math.max(minZ - target.anchor().z(), target.anchor().z() - minZ - width), 0);
            return Math.hypot(dx, dz) <= Math.nextUp(target.horizontalRadius())
                && minY <= Math.nextUp(target.anchor().y() + target.verticalTolerance())
                && minY + height >= Math.nextDown(target.anchor().y() - target.verticalTolerance());
        }
    }
    private record Arc(Cell from, Cell to) {}
    private final int horizontal, vertical;
    private final List<Cell> cells;
    private final Map<Arc, Double> arcs;
    private final PhysicalRoutingLandmarks landmarks;

    private PhysicalRoutingHierarchy(int horizontal, int vertical, List<Cell> cells, Map<Arc, Double> arcs,
            PhysicalRoutingLandmarks landmarks) {
        this.horizontal = horizontal;
        this.vertical = vertical;
        this.cells = List.copyOf(cells);
        this.arcs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(arcs));
        this.landmarks = landmarks;
    }

    public static PhysicalRoutingHierarchy empty() {
        return new PhysicalRoutingHierarchy(4, 1, List.of(), Map.of(), null);
    }

    public ToDoubleFunction<Vec3> to(PositionTarget target) {
        if (cells.isEmpty()) return ignored -> 0;

        // Collapsing each cell to zero cost keeps every physical directed route as a cheaper coarse route.
        var index = cellIndex();
        double[] distance = new double[cells.size()];
        Arrays.fill(distance, Double.POSITIVE_INFINITY);
        double width = (double) horizontal * NavigationPageId.BLOCKS_PER_SIDE;
        double height = (double) vertical * NavigationPageId.BLOCKS_PER_SIDE;
        for (int i = 0; i < cells.size(); i++) {
            if (cells.get(i).intersects(target, width, height)) distance[i] = 0;
        }
        boolean[] settled = new boolean[cells.size()];
        for (int count = 0; count < cells.size(); count++) {
            int nearest = -1;
            for (int i = 0; i < cells.size(); i++) {
                if (!settled[i] && (nearest < 0 || distance[i] < distance[nearest])) nearest = i;
            }
            if (nearest < 0 || !Double.isFinite(distance[nearest])) break;
            settled[nearest] = true;
            var end = cells.get(nearest);
            for (var entry : arcs.entrySet()) {
                if (!entry.getKey().to.equals(end)) continue;
                int from = index.get(entry.getKey().from);
                double cost = Math.max(0, Math.nextDown(distance[nearest] + entry.getValue()));
                distance[from] = Math.min(distance[from], cost);
            }
        }
        ToDoubleFunction<Cell> coarseBound = cell -> {
            var id = index.get(cell);
            double coarse = id == null || !Double.isFinite(distance[id]) ? 0 : Math.max(0, distance[id] - 1e-6);
            return coarse;
        };
        if (landmarks != null) return landmarks.to(target, coarseBound, horizontal, vertical);
        return point -> coarseBound.applyAsDouble(cell(point, width, height));
    }

    private Map<Cell, Integer> cellIndex() {
        var index = new HashMap<Cell, Integer>();
        for (int i = 0; i < cells.size(); i++) index.put(cells.get(i), i);
        return index;
    }

    byte[] encode() {
        var output = ByteBuffer.allocate(BYTES).putInt(horizontal).putInt(vertical).putInt(cells.size()).putInt(arcs.size());
        var index = cellIndex();
        for (var cell : cells) output.putInt(cell.x).putInt(cell.y).putInt(cell.z);
        for (var entry : arcs.entrySet()) output.putInt(index.get(entry.getKey().from))
            .putInt(index.get(entry.getKey().to)).putDouble(entry.getValue());
        if (landmarks != null) landmarks.encode(output);
        return output.array();
    }

    static PhysicalRoutingHierarchy decode(ByteBuffer input, boolean crossingCosts) throws IOException {
        int horizontal = input.getInt(), vertical = input.getInt(), count = input.getInt(), edges = input.getInt();
        if (horizontal < 1 || vertical < 1 || Integer.bitCount(horizontal) != 1 || Integer.bitCount(vertical) != 1
                || count < 0 || count > MAX_CELLS || edges < 0 || edges > MAX_ARCS)
            throw new InvalidNavigationArtifactException("Invalid physical routing hierarchy dimensions");
        var cells = new ArrayList<Cell>();
        for (int i = 0; i < count; i++) {
            var cell = new Cell(input.getInt(), input.getInt(), input.getInt());
            if (cells.contains(cell)) throw new InvalidNavigationArtifactException("Duplicate physical routing cell");
            cells.add(cell);
        }
        var arcs = new LinkedHashMap<Arc, Double>();
        for (int i = 0; i < edges; i++) {
            int from = input.getInt(), to = input.getInt();
            double cost = input.getDouble();
            if (from < 0 || from >= count || to < 0 || to >= count || from == to || !Double.isFinite(cost) || cost < 0
                    || arcs.put(new Arc(cells.get(from), cells.get(to)), cost) != null)
                throw new InvalidNavigationArtifactException("Invalid physical routing arc");
        }
        var landmarks = crossingCosts && input.remaining() >= Integer.BYTES && input.getInt(input.position()) != 0
            ? PhysicalRoutingLandmarks.decode(input) : null;
        while (input.hasRemaining()) if (input.get() != 0) throw new InvalidNavigationArtifactException("Trailing physical routing data");
        return new PhysicalRoutingHierarchy(horizontal, vertical, cells, arcs, landmarks);
    }

    static Cell cell(Vec3 point, double width, double height) {
        return new Cell((int) Math.floor(point.x / width), (int) Math.floor(point.y / height), (int) Math.floor(point.z / width));
    }

    static Cell cell(NavigationPageId id, int horizontal, int vertical) {
        return new Cell(Math.floorDiv(id.x(), horizontal), Math.floorDiv(id.y(), vertical), Math.floorDiv(id.z(), horizontal));
    }

    static final class Builder {
        private int horizontal = 4, vertical = 1;
        private final LinkedHashMap<Cell, Boolean> cells = new LinkedHashMap<>();
        private final LinkedHashMap<Arc, Double> arcs = new LinkedHashMap<>();
        private final PhysicalRoutingLandmarks.Builder landmarks;

        Builder(boolean crossingCosts, Runnable checkpoint) {
            landmarks = crossingCosts ? new PhysicalRoutingLandmarks.Builder(checkpoint) : null;
        }

        void accept(ShardedNavigationPage page) {
            if (landmarks != null) landmarks.accept(page);
            add(page.key().coordinate());
            if (page instanceof ShardedNavigationPage.Outgoing outgoing) {
                for (var arc : outgoing.entries()) {
                    add(arc.target().page());
                    var from = cell(page.key().coordinate(), horizontal, vertical);
                    var to = cell(arc.target().page(), horizontal, vertical);
                    if (!from.equals(to)) arcs.merge(new Arc(from, to), arc.cost(), Math::min);
                    compact();
                }
            }
        }

        private void add(NavigationPageId id) {
            cells.put(cell(id, horizontal, vertical), true);
            compact();
        }

        private void compact() {
            while (cells.size() > MAX_CELLS || arcs.size() > MAX_ARCS) {
                boolean shrinkY = horizontal >= 1 << 24;
                if (shrinkY) vertical *= 2;
                else horizontal *= 2;
                var oldCells = new ArrayList<>(cells.keySet());
                var oldArcs = new LinkedHashMap<>(arcs);
                cells.clear();
                arcs.clear();
                for (var cell : oldCells) cells.put(shrink(cell, shrinkY), true);
                for (var entry : oldArcs.entrySet()) {
                    var from = shrink(entry.getKey().from, shrinkY);
                    var to = shrink(entry.getKey().to, shrinkY);
                    if (!from.equals(to)) arcs.merge(new Arc(from, to), entry.getValue(), Math::min);
                }
            }
        }

        private static Cell shrink(Cell cell, boolean y) {
            return y ? new Cell(cell.x, Math.floorDiv(cell.y, 2), cell.z)
                : new Cell(Math.floorDiv(cell.x, 2), cell.y, Math.floorDiv(cell.z, 2));
        }

        PhysicalRoutingHierarchy finish() {
            int remaining = BYTES - Integer.BYTES * (4 + 3 * cells.size()) - (2 * Integer.BYTES + Double.BYTES) * arcs.size();
            var crossingCosts = landmarks == null ? null : landmarks.finish(remaining);
            return new PhysicalRoutingHierarchy(horizontal, vertical, new ArrayList<>(cells.keySet()), arcs, crossingCosts);
        }
    }
}
