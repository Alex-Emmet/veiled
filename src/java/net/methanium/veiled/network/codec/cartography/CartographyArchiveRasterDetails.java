package net.methanium.veiled.network.codec.cartography;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterDetailCompiler;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class CartographyArchiveRasterDetails implements PixelLayer.DetailIndex {
    private static final int LEVELS = RasterPageAddress.MAX_DETAIL;
    private static final int LEVEL_BYTES = Long.BYTES + Integer.BYTES;
    private static final int HEADER_BYTES = Long.BYTES + LEVELS * LEVEL_BYTES;
    private static final int SLOT_BYTES = Long.BYTES + 2 * Integer.BYTES;

    record Opened(PixelLayer.DetailIndex index, long nextOffset) {}
    private record Level(long start, int count, int columns, int rows) {}

    private final CartographyFrameStore store;
    private final long dataStart;
    private final Level[] levels;

    CartographyArchiveRasterDetails(CartographyFrameStore store, long dataStart, Level[] levels) {
        this.store = store;
        this.dataStart = dataStart;
        this.levels = levels;
    }

    static void write(RandomAccessFile file, MapPage page) throws IOException {
        requireDimensions(page.width(), page.height());
        long block = file.getFilePointer();
        file.seek(block + HEADER_BYTES);
        var directories = new DirectoryWriter[LEVELS];
        for (int i = 0; i < LEVELS; i++) {
            int detail = i + 1;
            int columns = grid(page.width(), detail), rows = grid(page.height(), detail);
            directories[i] = new DirectoryWriter(columns, rows);
        }
        RasterDetailCompiler.compile(page.drawing().pixels(), page.width(), page.height(), () -> {}, (detail, tile) ->
            directories[detail - 1].append(file, tile));
        for (var directory : directories) directory.write(file);
        long end = file.getFilePointer();

        file.seek(block);
        file.writeLong(end);
        for (var directory : directories) {
            file.writeLong(directory.start);
            file.writeInt(directory.count);
        }
        file.seek(end);
    }

    static Opened read(CartographyFrameStore store, long start, long archiveEnd, int width, int height) throws IOException {
        requireDimensions(width, height);
        if (start < 0 || archiveEnd - start < HEADER_BYTES) throw new IOException("Missing cartography raster detail index");
        var header = ByteBuffer.wrap(store.read(start, HEADER_BYTES));
        long end = header.getLong(), data = start + HEADER_BYTES;
        if (end < data || end > archiveEnd) throw new IOException("Invalid cartography raster detail bounds");

        var levels = new Level[LEVELS];
        long next = -1;
        for (int i = 0; i < LEVELS; i++) {
            long directory = header.getLong();
            int count = header.getInt();
            int cols = grid(width, i + 1), rows = grid(height, i + 1);
            long extent = (long) count * SLOT_BYTES;
            if (count < 0 || count > cols * rows || directory < data || directory > end || extent > end - directory
                    || next >= 0 && directory != next) {
                throw new IOException("Invalid cartography raster detail directory");
            }
            levels[i] = new Level(directory, count, cols, rows);
            next = directory + extent;
        }
        if (next != end) throw new IOException("Trailing cartography raster detail bytes");
        return new Opened(new CartographyArchiveRasterDetails(store, data, levels), end);
    }

    @Override public int entries(int detail) {
        return levels[detail - 1].count();
    }

    @Override public PixelTile tile(RasterPageAddress address) {
        var level = levels[address.detail() - 1];
        if (address.x() >= level.columns() || address.y() >= level.rows()) return null;
        int wanted = address.y() * level.columns() + address.x();
        int first = 0, last = level.count() - 1;
        try {
            while (first <= last) {
                int middle = (first + last) >>> 1;
                var slot = ByteBuffer.wrap(store.read(level.start() + (long) middle * SLOT_BYTES, SLOT_BYTES));
                long offset = slot.getLong();
                int length = slot.getInt(), key = slot.getInt();
                if (key < 0 || key >= level.columns() * level.rows()) throw new IOException("Invalid cartography raster detail key");
                if (key < wanted) first = middle + 1;
                else if (key > wanted) last = middle - 1;
                else return load(address, offset, length);
            }
            return null;
        } catch (IOException invalid) {
            throw new UncheckedIOException(invalid);
        }
    }

    private PixelTile load(RasterPageAddress address, long offset, int length) throws IOException {
        long directoryStart = levels[0].start();
        if (offset < dataStart || offset >= directoryStart || length < 1 || length > CartographyArchive.RECORD_BYTES
                || length > directoryStart - offset) throw new IOException("Invalid cartography raster detail record");
        var tile = store.cached(offset, length * 4 + 128, () -> readTile(offset, length)).getFirst();
        if (tile.tileX() != address.x() || tile.tileY() != address.y()) throw new IOException("Cartography raster detail address mismatch");
        return tile;
    }

    private List<PixelTile> readTile(long offset, int length) {
        try {
            return List.of(CartographyArchive.decode(store.read(offset, length), PixelCodec::readTile));
        } catch (IOException invalid) {
            throw new UncheckedIOException(invalid);
        }
    }

    static void validate(MapPage page, Runnable checkpoint) throws IOException {
        var raster = page.drawing().pixels();
        var details = raster.details();
        if (details == null) return;
        int[] expected = new int[LEVELS];
        try {
            RasterDetailCompiler.compile(raster, page.width(), page.height(), checkpoint, (detail, tile) -> {
                var address = new RasterPageAddress(tile.tileX(), tile.tileY(), detail);
                if (!Objects.equals(details.tile(address), tile)) throw new IOException("Cartography raster detail does not match source");
                expected[detail - 1]++;
            });
        } catch (UncheckedIOException invalid) {
            throw invalid.getCause();
        }
        for (int detail = 1; detail <= LEVELS; detail++) {
            if (details.entries(detail) != expected[detail - 1]) throw new IOException("Unreferenced cartography raster detail");
        }
    }

    private static int grid(int pixels, int detail) {
        return Math.ceilDiv(pixels, PixelTile.SIZE << detail);
    }

    private static void requireDimensions(int width, int height) throws IOException {
        int limit = CartographyLimits.PAGE_DIMENSION;
        if (width < 1 || width > limit || height < 1 || height > limit) {
            throw new IOException("Invalid cartography raster detail dimensions");
        }
    }

    private static final class DirectoryWriter {
        private final int columns;
        private final long[] offsets;
        private final int[] lengths;
        private int count;
        private long start;

        DirectoryWriter(int columns, int rows) {
            this.columns = columns;
            offsets = new long[columns * rows];
            lengths = new int[offsets.length];
        }

        void append(RandomAccessFile file, PixelTile tile) throws IOException {
            int key = tile.tileY() * columns + tile.tileX();
            byte[] bytes = CartographyArchive.encode(buffer -> PixelCodec.writeTile(buffer, tile));
            offsets[key] = file.getFilePointer();
            lengths[key] = bytes.length;
            count++;
            file.write(bytes);
        }

        void write(RandomAccessFile file) throws IOException {
            start = file.getFilePointer();
            for (int key = 0; key < lengths.length; key++) {
                if (lengths[key] == 0) continue;
                file.writeLong(offsets[key]);
                file.writeInt(lengths[key]);
                file.writeInt(key);
            }
        }
    }
}
