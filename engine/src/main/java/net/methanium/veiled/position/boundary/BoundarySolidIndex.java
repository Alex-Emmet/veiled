package net.methanium.veiled.position.boundary;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class BoundarySolidIndex {
    private static final int SWEEP_NODE_BUDGET = 32_768;

    static final class SweepBudgetExceeded extends RuntimeException {
        SweepBudgetExceeded() { super(null, null, false, false); }
    }

    private static final Comparator<BoundaryBox> X_ORDER = Comparator.comparingDouble(BoundaryBox::minX);
    private static final Comparator<BoundaryBox> Z_ORDER = Comparator.comparingDouble(BoundaryBox::minZ);

    private record Node(BoundaryBox bounds, Node left, Node right) {}

    private final Node root;
    private final int solids;

    BoundarySolidIndex(List<BoundaryBox> boxes) {
        this(boxes, X_ORDER);
    }

    static BoundarySolidIndex fromOrderedLeaves(List<BoundaryBox> boxes) {
        return new BoundarySolidIndex(boxes, null);
    }

    private BoundarySolidIndex(List<BoundaryBox> boxes, Comparator<BoundaryBox> order) {
        root = build(boxes.toArray(BoundaryBox[]::new), 0, boxes.size(), order);
        solids = boxes.size();
    }

    long estimatedBytes() { return 160L * solids; }

    List<BoundaryBox> orderedLeaves() {
        var boxes = new ArrayList<BoundaryBox>(solids);
        appendLeaves(root, boxes);
        return boxes;
    }

    List<BoundaryBox> query(double minX, double minZ, double maxX, double maxZ) {
        var matches = new ArrayList<BoundaryBox>();
        collect(root, minX, minZ, maxX, maxZ, matches, Integer.MAX_VALUE);
        return matches;
    }

    List<BoundaryBox> querySweep(double minX, double minZ, double maxX, double maxZ) {
        var matches = new ArrayList<BoundaryBox>();
        collect(root, minX, minZ, maxX, maxZ, matches, SWEEP_NODE_BUDGET);
        return matches;
    }

    private static Node build(BoundaryBox[] boxes, int start, int end, Comparator<BoundaryBox> order) {
        if (start == end) return null;
        if (end - start == 1) return new Node(boxes[start], null, null);
        Comparator<BoundaryBox> next = null;
        if (order != null) {
            Arrays.sort(boxes, start, end, order);
            next = order == X_ORDER ? Z_ORDER : X_ORDER;
        }
        int middle = start + (end - start) / 2;
        var left = build(boxes, start, middle, next);
        var right = build(boxes, middle, end, next);
        var a = left.bounds();
        var b = right.bounds();
        return new Node(new BoundaryBox(Math.min(a.minX(), b.minX()), Math.min(a.minZ(), b.minZ()),
            Math.max(a.maxX(), b.maxX()), Math.max(a.maxZ(), b.maxZ())), left, right);
    }

    private static void appendLeaves(Node node, List<BoundaryBox> boxes) {
        if (node == null) return;
        if (node.left() == null) {
            boxes.add(node.bounds());
            return;
        }
        appendLeaves(node.left(), boxes);
        appendLeaves(node.right(), boxes);
    }

    private static int collect(Node node, double minX, double minZ, double maxX, double maxZ,
                               List<BoundaryBox> matches, int remaining) {
        if (node == null) return remaining;
        if (remaining == 0) throw new SweepBudgetExceeded();
        remaining--;
        var bounds = node.bounds();
        if (maxX < bounds.minX() || minX > bounds.maxX() || maxZ < bounds.minZ() || minZ > bounds.maxZ()) return remaining;
        if (node.left() == null) {
            matches.add(bounds);
            return remaining;
        }
        remaining = collect(node.left(), minX, minZ, maxX, maxZ, matches, remaining);
        return collect(node.right(), minX, minZ, maxX, maxZ, matches, remaining);
    }
}
