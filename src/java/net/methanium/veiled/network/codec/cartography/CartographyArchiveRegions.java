package net.methanium.veiled.network.codec.cartography;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.map.cartography.model.CartographyRegionBounds;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;

final class CartographyArchiveRegions {
    static final long NO_MATCH = (long) Integer.MIN_VALUE - 1;
    private static final int NODE_BYTES = Integer.BYTES * 8;

    private record Entry(int ordinal, CartographyRegionBounds bounds, int priority) {}

    // A negative child is the complemented region ordinal. Other nodes store their right child.
    private record Node(CartographyRegionBounds bounds, int priority, int child) {}

    private final CartographyFrameStore store;
    private final List<MapWorldRegion> regions;
    private final long start;
    private final Node root;

    CartographyArchiveRegions(CartographyFrameStore store, List<MapWorldRegion> regions, long start) throws IOException {
        this.store = store;
        this.regions = regions;
        this.start = start;
        root = regions.isEmpty() ? null : read(0);
    }

    static long bytes(int regions) {
        return (regions == 0 ? 0 : 2L * regions - 1) * NODE_BYTES;
    }

    private static int nodes(int regions) {
        return regions == 0 ? 0 : Math.toIntExact(2L * regions - 1);
    }

    static void write(RandomAccessFile file, List<MapWorldRegion> regions) throws IOException {
        if (regions.isEmpty()) return;

        var entries = new Entry[regions.size()];
        int ordinal = 0;
        for (var region : regions) {
            entries[ordinal] = new Entry(ordinal, CartographyRegionBounds.of(region), region.priority());
            ordinal++;
        }
        write(file, entries, 0, entries.length, 0);
    }

    private static void write(RandomAccessFile file, Entry[] entries, int start, int end, int ordinal) throws IOException {
        var first = entries[start];
        var bounds = first.bounds;
        int priority = first.priority;
        for (int index = start + 1; index < end; index++) {
            bounds = bounds.union(entries[index].bounds);
            priority = Math.max(priority, entries[index].priority);
        }

        int middle = start + (end - start) / 2;
        boolean leaf = end - start == 1;
        int child = leaf ? ~first.ordinal : ordinal + 1 + nodes(middle - start);
        var data = ByteBuffer.allocate(NODE_BYTES).putInt(bounds.minX()).putInt(bounds.minY()).putInt(bounds.minZ())
            .putInt(bounds.maxX()).putInt(bounds.maxY()).putInt(bounds.maxZ()).putInt(priority).putInt(child);
        file.write(data.array());
        if (!leaf) {
            int axis = bounds.longestAxis();
            Arrays.sort(entries, start, end, Comparator.comparingLong(entry -> entry.bounds.twiceCenter(axis)));
            write(file, entries, start, middle, ordinal + 1);
            write(file, entries, middle, end, child);
        }
    }

    long match(double x, double y, double z, long best) throws IOException {
        return root == null ? best : match(root, 0, x, y, z, best);
    }

    private long match(Node node, int ordinal, double x, double y, double z, long best) throws IOException {
        if (node.priority <= best || !node.bounds.contains(x, y, z)) return best;
        if (node.child < 0) {
            var region = regions.get(~node.child);
            return region.contains(x, y, z) ? Math.max(best, region.priority()) : best;
        }

        long left = match(read(ordinal + 1), ordinal + 1, x, y, z, best);
        if (left == node.priority) return left;
        return match(read(node.child), node.child, x, y, z, left);
    }

    private Node read(int ordinal) throws IOException {
        var data = ByteBuffer.wrap(store.read(start + (long) ordinal * NODE_BYTES, NODE_BYTES));
        var bounds = new CartographyRegionBounds(data.getInt(), data.getInt(), data.getInt(), data.getInt(), data.getInt(), data.getInt());
        int priority = data.getInt();
        int child = data.getInt();
        if (child < 0 ? ~child >= regions.size() : child <= ordinal + 1 || child >= nodes(regions.size())) {
            throw new IOException("Invalid cartography archive region index");
        }
        return new Node(bounds, priority, child);
    }
}
