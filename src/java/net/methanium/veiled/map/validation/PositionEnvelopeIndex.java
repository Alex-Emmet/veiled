package net.methanium.veiled.map.validation;

import java.util.Arrays;
import java.util.List;
import java.util.function.IntConsumer;
import net.methanium.veiled.map.model.position.PositionRegion;

final class PositionEnvelopeIndex {
    private record Entry(int index, PositionRegion region) {}
    private record Bounds(double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
        static Bounds of(PositionRegion region) {
            return new Bounds(region.x() - region.radius(), region.x() + region.radius(),
                region.y() - region.target().verticalTolerance(), region.y() + region.target().verticalTolerance(),
                region.z() - region.radius(), region.z() + region.radius());
        }

        Bounds union(Bounds other) {
            return new Bounds(Math.min(minX, other.minX), Math.max(maxX, other.maxX),
                Math.min(minY, other.minY), Math.max(maxY, other.maxY), Math.min(minZ, other.minZ), Math.max(maxZ, other.maxZ));
        }

        boolean intersects(Bounds other) {
            return minX < other.maxX && maxX > other.minX && minY < other.maxY && maxY > other.minY
                && minZ < other.maxZ && maxZ > other.minZ;
        }
    }
    private record Node(Bounds bounds, Entry entry, Node left, Node right) {}
    private final Node root;

    PositionEnvelopeIndex(List<PositionRegion> regions) {
        var entries = new java.util.ArrayList<Entry>();
        for (int index = 0; index < regions.size(); index++) {
            if (regions.get(index) != null) entries.add(new Entry(index, regions.get(index)));
        }
        root = build(entries.toArray(Entry[]::new), 0, entries.size(), 0);
    }

    void visit(PositionRegion region, IntConsumer visitor) {
        visit(root, Bounds.of(region), visitor);
    }

    private static Node build(Entry[] entries, int first, int last, int depth) {
        if (first == last) return null;
        Arrays.sort(entries, first, last, java.util.Comparator.comparingDouble(value ->
            depth % 2 == 0 ? value.region().x() : value.region().z()));
        int middle = first + (last - first) / 2;
        Entry entry = entries[middle];
        Node left = build(entries, first, middle, depth + 1);
        Node right = build(entries, middle + 1, last, depth + 1);
        Bounds bounds = Bounds.of(entry.region());
        if (left != null) bounds = bounds.union(left.bounds());
        if (right != null) bounds = bounds.union(right.bounds());
        return new Node(bounds, entry, left, right);
    }

    private static void visit(Node node, Bounds query, IntConsumer visitor) {
        if (node == null || !node.bounds().intersects(query)) return;
        if (Bounds.of(node.entry().region()).intersects(query)) visitor.accept(node.entry().index());
        visit(node.left(), query, visitor);
        visit(node.right(), query, visitor);
    }
}
