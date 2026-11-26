package net.methanium.veiled.client.screen.cartography.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;

final class MapOverlayIndex {
    private static final int MAX_VISITS = 2048;
    private static final int UNKNOWN_WIDTH = Integer.MAX_VALUE;

    record Bounds(double left, double top, double right, double bottom) {
        Bounds join(Bounds other) {
            return new Bounds(Math.min(left, other.left), Math.min(top, other.top),
                Math.max(right, other.right), Math.max(bottom, other.bottom));
        }

        boolean intersects(MapPoint minimum, MapPoint maximum, double extraWidth, double extraHeight) {
            return left <= maximum.x() && top <= maximum.y()
                && right + extraWidth >= minimum.x() && bottom + extraHeight >= minimum.y();
        }
    }

    record Entry(String id, Bounds bounds, double minimumZoom, double maximumZoom, int priority) {
        static Entry label(MapElement element) {
            var label = (MapElement.Label) element;
            var point = label.position();
            return new Entry(label.id(), new Bounds(point.x(), point.y(), point.x(), point.y()),
                label.style().minimumZoom(), label.style().maximumZoom(), label.style().priority());
        }

        static Entry hotspot(MapHotspot hotspot) {
            Bounds bounds = new Bounds(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY);
            for (var point : hotspot.polygon()) bounds = bounds.join(new Bounds(point.x(), point.y(), point.x(), point.y()));
            return new Entry(hotspot.id(), bounds, 0, Double.POSITIVE_INFINITY, 0);
        }

        static Entry region(MapWorldRegion region) {
            return new Entry(region.id(), new Bounds(region.minX(), region.minZ(), region.maxX(), region.maxZ()),
                region.minY(), region.maxY(), region.priority());
        }
    }

    private static final class Node {
        final Bounds bounds;
        final double minimumZoom;
        final double maximumZoom;
        final int priority;
        final int ordinal;
        final Node left;
        final Node right;
        Node parent;
        long measuredEpoch = -1;
        int measuredWidth;

        Node(Entry entry, int ordinal) {
            bounds = entry.bounds();
            minimumZoom = entry.minimumZoom();
            maximumZoom = entry.maximumZoom();
            priority = entry.priority();
            this.ordinal = ordinal;
            left = null;
            right = null;
        }

        Node(Node left, Node right) {
            bounds = left.bounds.join(right.bounds);
            minimumZoom = Math.min(left.minimumZoom, right.minimumZoom);
            maximumZoom = Math.max(left.maximumZoom, right.maximumZoom);
            var first = PRIORITY.compare(left, right) <= 0 ? left : right;
            priority = first.priority;
            ordinal = first.ordinal;
            this.left = left;
            this.right = right;
            left.parent = this;
            right.parent = this;
        }

        int width(long epoch) { return measuredEpoch == epoch ? measuredWidth : UNKNOWN_WIDTH; }
    }

    private static final Comparator<Node> PRIORITY = Comparator.comparingInt((Node node) -> node.priority).reversed()
        .thenComparingInt(node -> node.ordinal);
    private final Map<String, Node> ids = new HashMap<>();
    private final Node[] nodes;
    private final Node root;

    <T> MapOverlayIndex(List<T> rows, Function<T, Entry> metadata) {
        nodes = new Node[rows.size()];
        int ordinal = 0;
        for (var row : rows) {
            var entry = metadata.apply(row);
            var node = new Node(entry, ordinal);
            ids.put(entry.id(), node);
            nodes[ordinal++] = node;
        }
        root = nodes.length == 0 ? null : tree(nodes.clone(), 0, nodes.length);
    }

    private static Node tree(Node[] leaves, int start, int end) {
        if (end - start == 1) return leaves[start];

        Bounds bounds = leaves[start].bounds;
        for (int i = start + 1; i < end; i++) bounds = bounds.join(leaves[i].bounds);
        boolean horizontal = bounds.right() - bounds.left() >= bounds.bottom() - bounds.top();
        Arrays.sort(leaves, start, end, Comparator.comparingDouble(node -> horizontal
            ? node.bounds.left() + node.bounds.right() : node.bounds.top() + node.bounds.bottom()));
        int middle = (start + end) >>> 1;
        return new Node(tree(leaves, start, middle), tree(leaves, middle, end));
    }

    int ordinal(String id) {
        var node = ids.get(id);
        return node == null ? -1 : node.ordinal;
    }

    int compare(int first, int second) { return PRIORITY.compare(nodes[first], nodes[second]); }

    void measured(int ordinal, int width, long epoch) {
        var node = nodes[ordinal];
        while (node != null && (node.measuredEpoch != epoch || node.measuredWidth != width)) {
            node.measuredEpoch = epoch;
            node.measuredWidth = width;
            node = node.parent;
            if (node != null) width = Math.max(node.left.width(epoch), node.right.width(epoch));
        }
    }

    List<Integer> visible(MapPoint top, MapPoint bottom, double zoom, double widthFactor, double lineHeight, long epoch, int limit) {
        if (root == null) return List.of();
        var result = new ArrayList<Integer>();
        var pending = new PriorityQueue<>(PRIORITY);
        pending.add(root);
        for (int visited = 0; visited < MAX_VISITS && !pending.isEmpty() && result.size() < limit; visited++) {
            var node = pending.remove();
            int width = node.width(epoch);
            double extra = widthFactor == 0 ? 0 : width == UNKNOWN_WIDTH ? Double.POSITIVE_INFINITY : width * widthFactor;
            if (zoom < node.minimumZoom || zoom > node.maximumZoom || !node.bounds.intersects(top, bottom, extra, lineHeight)) continue;
            if (node.left == null) {
                result.add(node.ordinal);
            } else {
                pending.add(node.left);
                pending.add(node.right);
            }
        }
        return result;
    }
}
