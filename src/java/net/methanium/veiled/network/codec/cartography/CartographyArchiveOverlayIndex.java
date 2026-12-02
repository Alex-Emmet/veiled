package net.methanium.veiled.network.codec.cartography;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.CartographyRows.Bounds;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;

final class CartographyArchiveOverlayIndex {
    private static final int BLOCK_ROWS = CartographyRows.ROWS_PER_BLOCK;
    private static final int BOUNDS_BYTES = 4 * Double.BYTES;
    private static final int BLOCKS_PER_READ = 64;
    private static final Bounds EMPTY = new Bounds(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
        Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY);

    record Opened(CartographyArchiveOverlayIndex labels, CartographyArchiveOverlayIndex hotspots, long nextOffset) {}

    private final CartographyFrameStore store;
    private final long offset;
    private final int rows;

    private CartographyArchiveOverlayIndex(CartographyFrameStore store, long offset, int rows) {
        this.store = store;
        this.offset = offset;
        this.rows = rows;
    }

    static void write(RandomAccessFile file, MapPage page) throws IOException {
        writeBounds(file, page.drawing().elements(), CartographyArchiveOverlayIndex::labelBounds);
        writeBounds(file, page.hotspots(), CartographyArchiveOverlayIndex::polygonBounds);
    }

    static void verify(MapPage page, CartographyArchiveOverlayIndex labels, CartographyArchiveOverlayIndex hotspots)
            throws IOException {
        labels.verify(page.drawing().elements(), CartographyArchiveOverlayIndex::labelBounds);
        hotspots.verify(page.hotspots(), CartographyArchiveOverlayIndex::polygonBounds);
    }

    private static Bounds labelBounds(MapElement element) {
        var point = ((MapElement.Label) element).position();
        return new Bounds(point.x(), point.y(), point.x(), point.y());
    }

    private static Bounds polygonBounds(MapHotspot hotspot) {
        var bounds = EMPTY;
        for (var point : hotspot.polygon()) {
            bounds = bounds.union(new Bounds(point.x(), point.y(), point.x(), point.y()));
        }
        return bounds;
    }

    private static <T> void writeBounds(RandomAccessFile file, List<T> rows, Function<T, Bounds> boundsOf) throws IOException {
        for (int block = 0; block < blocks(rows.size()); block++) {
            int start = block * BLOCK_ROWS;
            var bounds = blockBounds(rows, start, boundsOf);
            file.writeDouble(bounds.left());
            file.writeDouble(bounds.top());
            file.writeDouble(bounds.right());
            file.writeDouble(bounds.bottom());
        }
    }

    private <T> void verify(List<T> source, Function<T, Bounds> boundsOf) throws IOException {
        if (source.isEmpty()) return;

        int total = blocks(rows);
        for (int first = 0; first < total; first += BLOCKS_PER_READ) {
            var stored = readBounds(first, Math.min(BLOCKS_PER_READ, total - first));
            for (int index = 0; index < stored.size(); index++) {
                if (!stored.get(index).equals(blockBounds(source, (first + index) * BLOCK_ROWS, boundsOf))) {
                    throw new IOException("Cartography overlay index differs from the source rows");
                }
            }
        }
    }

    private static <T> Bounds blockBounds(List<T> rows, int start, Function<T, Bounds> boundsOf) {
        var bounds = EMPTY;
        for (int row = start; row < start + Math.min(BLOCK_ROWS, rows.size() - start); row++) {
            bounds = bounds.union(boundsOf.apply(rows.get(row)));
        }
        return bounds;
    }

    static Opened read(CartographyFrameStore store, long start, long archiveEnd, int labels, int hotspots) throws IOException {
        long hotspotStart = start + (long) blocks(labels) * BOUNDS_BYTES;
        long end = hotspotStart + (long) blocks(hotspots) * BOUNDS_BYTES;
        if (end > archiveEnd) throw new IOException("Invalid cartography overlay index bounds");
        return new Opened(new CartographyArchiveOverlayIndex(store, start, labels),
            new CartographyArchiveOverlayIndex(store, hotspotStart, hotspots), end);
    }

    int nextWithin(int first, int end, Bounds region) {
        if (first >= end) return end;

        int total = blocks(rows);
        int limit = blocks(end);
        int block = first / BLOCK_ROWS;
        while (block < limit) {
            int chunk = block - block % BLOCKS_PER_READ;
            var bounds = store.cached(offset + (long) chunk * BOUNDS_BYTES,
                Math.min(BLOCKS_PER_READ, total - chunk) * 64 + 128, () -> {
                    try {
                        return readBounds(chunk, Math.min(BLOCKS_PER_READ, total - chunk));
                    } catch (IOException failure) {
                        throw new UncheckedIOException("Could not read cartography overlay index", failure);
                    }
                });
            for (; block < limit && block < chunk + bounds.size(); block++) {
                if (bounds.get(block - chunk).intersects(region)) return Math.max(first, block * BLOCK_ROWS);
            }
        }
        return end;
    }

    private List<Bounds> readBounds(int first, int count) throws IOException {
        var data = ByteBuffer.wrap(store.read(offset + (long) first * BOUNDS_BYTES, count * BOUNDS_BYTES));
        var values = new ArrayList<Bounds>(count);
        for (int index = 0; index < count; index++) {
            var bounds = new Bounds(data.getDouble(), data.getDouble(), data.getDouble(), data.getDouble());
            if (!bounds.equals(EMPTY) && !(Double.isFinite(bounds.left()) && Double.isFinite(bounds.top())
                    && Double.isFinite(bounds.right()) && Double.isFinite(bounds.bottom())
                    && bounds.left() <= bounds.right() && bounds.top() <= bounds.bottom())) {
                throw new IOException("Invalid cartography overlay block bounds");
            }
            values.add(bounds);
        }
        return List.copyOf(values);
    }

    private static int blocks(int rows) {
        return Math.ceilDiv(rows, BLOCK_ROWS);
    }
}
