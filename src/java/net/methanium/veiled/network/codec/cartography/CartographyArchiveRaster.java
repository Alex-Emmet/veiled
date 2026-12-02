package net.methanium.veiled.network.codec.cartography;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.AbstractList;
import java.util.Objects;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.TileAddress;

final class CartographyArchiveRaster extends AbstractList<PixelTile> {
    static final int SLOT_BYTES = 3 * Long.BYTES + Integer.BYTES;
    private static final int HEADER_BYTES = 2 * Long.BYTES + Integer.BYTES;

    record Slot(TileAddress address, long offset, int length) {
        static Slot read(ByteBuffer input) {
            var address = new TileAddress(input.getLong(), input.getLong());
            return new Slot(address, input.getLong(), input.getInt());
        }

        void write(RandomAccessFile output) throws IOException {
            output.writeLong(address.x());
            output.writeLong(address.y());
            output.writeLong(offset);
            output.writeInt(length);
        }
    }

    private final CartographyFrameStore store;
    private final int count;
    private final int width, height;
    private final long directory;
    private final long data;
    private final long end;

    private CartographyArchiveRaster(CartographyFrameStore store, int count, int width, int height,
            long directory, long data, long end) {
        this.store = store;
        this.count = count;
        this.width = width;
        this.height = height;
        this.directory = directory;
        this.data = data;
        this.end = end;
    }

    static void write(RandomAccessFile file, PixelLayer layer) throws IOException {
        long header = file.getFilePointer();
        file.writeLong(layer.encodedBytes());
        file.writeLong(0);
        file.writeInt(layer.tiles().size());
        long slot = file.getFilePointer();
        file.seek(slot + (long) layer.tiles().size() * SLOT_BYTES);
        for (var tile : layer.tiles()) {
            long offset = file.getFilePointer();
            var bytes = tile.pixels();
            file.write(bytes);
            file.seek(slot);
            new Slot(tile.address(), offset, bytes.length).write(file);
            slot += SLOT_BYTES;
            file.seek(offset + bytes.length);
        }

        long end = file.getFilePointer();
        file.seek(header + Long.BYTES);
        file.writeLong(end);
        file.seek(end);
    }

    static CartographyArchiveRaster read(CartographyFrameStore store, long start, long archiveEnd, int width, int height)
            throws IOException {
        if (archiveEnd - start < HEADER_BYTES) throw new IOException("Missing cartography raster index");
        var header = ByteBuffer.wrap(store.read(start, HEADER_BYTES));
        long bytes = header.getLong(), end = header.getLong();
        int count = header.getInt();
        long directory = start + HEADER_BYTES;
        long data = directory + (long) count * SLOT_BYTES;
        if (count < 0 || data < directory || end < data || end > archiveEnd || bytes != end - data
                || bytes < (long) count * 6 || bytes > (long) count * PixelTile.CELLS * 6) {
            throw new IOException("Invalid cartography raster directory");
        }
        return new CartographyArchiveRaster(store, count, width, height, directory, data, end);
    }

    long end() { return end; }

    PixelLayer layer(PixelLayer.DetailIndex details) {
        return PixelLayer.indexed(this, this::coordinate, end - data, details);
    }

    private TileAddress coordinate(int ordinal) { return slot(ordinal).address(); }

    private Slot slot(int ordinal) {
        try {
            var entry = Slot.read(ByteBuffer.wrap(store.read(
                directory + (long) Objects.checkIndex(ordinal, count) * SLOT_BYTES, SLOT_BYTES)));
            var coordinate = entry.address();
            if (coordinate.x() >= Math.ceilDiv(width, PixelTile.SIZE) || coordinate.y() >= Math.ceilDiv(height, PixelTile.SIZE)
                    || entry.offset() < data || entry.offset() > end || entry.length() > end - entry.offset()
                    || entry.length() < 6 || entry.length() > PixelTile.CELLS * 6) {
                throw new IOException("Invalid cartography raster slot");
            }
            return entry;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @Override public int size() { return count; }

    @Override public PixelTile get(int index) {
        var entry = slot(index);
        return store.cachedRow(entry.offset(), entry.length() * 4 + 128,
            () -> new PixelTile(Math.toIntExact(entry.address().x()), Math.toIntExact(entry.address().y()),
                store.read(entry.offset(), entry.length())));
    }
}
