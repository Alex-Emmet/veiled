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
        for (int start = 0; start < rows.size(); start += BLOCK_ROWS) {
            var bounds = blockBounds(rows, start, boundsOf);
            file.writeDouble(bounds.left());
            file.writeDouble(bounds.top());
            file.writeDouble(bounds.right());
            file.writeDouble(bounds.bottom());
        }
    }

    private <T> void verify(List<T> source, Function<T, Bounds> boundsOf) throws IOException {
        if (source.isEmpty()) return;

        List<Bounds> stored = readBounds();
        for (int i = 0; i < stored.size(); i++) {
            if (!stored.get(i).equals(blockBounds(source, i * BLOCK_ROWS, boundsOf))) {
                throw new IOException("Cartography overlay index differs from the source rows");
            }
        }
    }

    private static <T> Bounds blockBounds(List<T> rows, int start, Function<T, Bounds> boundsOf) {
        var bounds = EMPTY;
        for (int row = start; row < Math.min(start + BLOCK_ROWS, rows.size()); row++) {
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

    int nextWithin(int first, Bounds region) {
        if (first >= rows) return rows;

        int blockCount = blocks(rows);
        var bounds = store.cached(offset, blockCount * 64 + 128, () -> {
            try {
                return readBounds();
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not read cartography overlay index", failure);
            }
        });
        for (int block = first / BLOCK_ROWS; block < blockCount; block++) {
            if (bounds.get(block).intersects(region)) return Math.max(first, block * BLOCK_ROWS);
        }
        return rows;
    }

    private List<Bounds> readBounds() throws IOException {
        int count = blocks(rows);
        var data = ByteBuffer.wrap(store.read(offset, count * BOUNDS_BYTES));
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
