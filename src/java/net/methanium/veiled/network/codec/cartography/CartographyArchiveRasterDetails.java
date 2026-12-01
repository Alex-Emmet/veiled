package net.methanium.veiled.network.codec.cartography;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterDetailCompiler;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.raster.TileAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class CartographyArchiveRasterDetails implements PixelLayer.DetailIndex {
    private static final int HISTORICAL_LEVELS = 8;
    private static final int LEVEL_BYTES = Long.BYTES + Integer.BYTES;
    private static final int HISTORICAL_SLOT_BYTES = Long.BYTES + 2 * Integer.BYTES;

    record Opened(PixelLayer.DetailIndex index, long nextOffset) {}
    private record Level(long start, int count, int columns, int rows) {}

    private final CartographyFrameStore store;
    private final long dataStart;
    private final Level[] levels;
    private final boolean sparse;

    CartographyArchiveRasterDetails(CartographyFrameStore store, long dataStart, Level[] levels, boolean sparse) {
        this.store = store;
        this.dataStart = dataStart;
        this.levels = levels;
        this.sparse = sparse;
    }

    static void write(RandomAccessFile file, MapPage page, boolean sparse) throws IOException {
        requireDimensions(page.width(), page.height());
        int levels = levels(page.width(), page.height(), sparse);
        long block = file.getFilePointer();
        file.seek(block + headerBytes(levels));
        long[] starts = new long[levels];
        int[] counts = new int[levels];
        Path slots = Files.createTempFile("veiled-cartography-detail", ".index");
        try (var spool = new RandomAccessFile(slots.toFile(), "rw")) {
            RasterDetailCompiler.compile(page.drawing().pixels(), page.width(), page.height(), levels, () -> {}, (detail, tile) -> {
                byte[] bytes = CartographyArchive.encode(buffer -> PixelCodec.writeTile(buffer, tile));
                var entry = new CartographyArchiveRaster.Slot(tile.address(), file.getFilePointer(), bytes.length);
                counts[detail - 1] = Math.incrementExact(counts[detail - 1]);
                file.write(bytes);
                spool.writeByte(detail);
                entry.write(spool);
            });

            long endOfSlots = spool.length();
            for (int detail = 1; detail <= levels; detail++) {
                starts[detail - 1] = file.getFilePointer();
                if (counts[detail - 1] == 0) continue;
                spool.seek(0);
                while (spool.getFilePointer() < endOfSlots) {
                    int level = spool.readUnsignedByte();
                    var address = new TileAddress(spool.readLong(), spool.readLong());
                    long offset = spool.readLong();
                    int bytes = spool.readInt();
                    if (level != detail) continue;
                    if (sparse) new CartographyArchiveRaster.Slot(address, offset, bytes).write(file);
                    else {
                        file.writeLong(offset);
                        file.writeInt(bytes);
                        file.writeInt(Math.toIntExact(address.y() * grid(page.width(), detail) + address.x()));
                    }
                }
            }
        } finally {
            Files.deleteIfExists(slots);
        }
        long end = file.getFilePointer();
        file.seek(block);
        file.writeLong(end);
        for (int i = 0; i < levels; i++) {
            file.writeLong(starts[i]);
            file.writeInt(counts[i]);
        }
        file.seek(end);
    }

    static Opened read(CartographyFrameStore store, long start, long archiveEnd, int width, int height,
            boolean sparse) throws IOException {
        requireDimensions(width, height);
        int countLevels = levels(width, height, sparse);
        int headerBytes = headerBytes(countLevels);
        if (start < 0 || archiveEnd - start < headerBytes) throw new IOException("Missing cartography raster detail index");
        var header = ByteBuffer.wrap(store.read(start, headerBytes));
        long end = header.getLong(), data = start + headerBytes;
        if (end < data || end > archiveEnd) throw new IOException("Invalid cartography raster detail bounds");

        var levels = new Level[countLevels];
        long next = -1;
        for (int i = 0; i < levels.length; i++) {
            long directory = header.getLong();
            int count = header.getInt();
            int cols = grid(width, i + 1), rows = grid(height, i + 1);
            long extent = (long) count * slotBytes(sparse);
            if (count < 0 || count > (long) cols * rows || directory < data || directory > end || extent > end - directory
                    || next >= 0 && directory != next) {
                throw new IOException("Invalid cartography raster detail directory");
            }
            levels[i] = new Level(directory, count, cols, rows);
            next = directory + extent;
        }
        if (next != end) throw new IOException("Trailing cartography raster detail bytes");
        return new Opened(new CartographyArchiveRasterDetails(store, data, levels, sparse), end);
    }

    @Override public int maxDetail() { return levels.length; }

    @Override public int entries(int detail) {
        return levels[detail - 1].count();
    }

    @Override public PixelTile tile(RasterPageAddress address) {
        var level = levels[address.detail() - 1];
        if (address.x() >= level.columns() || address.y() >= level.rows()) return null;
        var wanted = new TileAddress(address.x(), address.y());
        int first = 0, last = level.count() - 1;
        int bytes = slotBytes(sparse);
        try {
            while (first <= last) {
                int middle = first + (last - first) / 2;
                var entry = ByteBuffer.wrap(store.read(level.start() + (long) middle * bytes, bytes));
                var slot = sparse ? CartographyArchiveRaster.Slot.read(entry) : historicalSlot(entry, level);
                if (slot.address().x() >= level.columns() || slot.address().y() >= level.rows())
                    throw new IOException("Invalid cartography raster detail key");
                int order = slot.address().compareTo(wanted);
                if (order < 0) first = middle + 1;
                else if (order > 0) last = middle - 1;
                else return load(address, slot.offset(), slot.length());
            }
            return null;
        } catch (IOException invalid) {
            throw new UncheckedIOException(invalid);
        }
    }

    private static CartographyArchiveRaster.Slot historicalSlot(ByteBuffer entry, Level level) throws IOException {
        long offset = entry.getLong();
        int length = entry.getInt(), key = entry.getInt();
        if (key < 0) throw new IOException("Invalid cartography raster detail key");
        return new CartographyArchiveRaster.Slot(new TileAddress(key % level.columns(), key / level.columns()), offset, length);
    }

    private static int slotBytes(boolean sparse) {
        return sparse ? CartographyArchiveRaster.SLOT_BYTES : HISTORICAL_SLOT_BYTES;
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
        int levels = details.maxDetail();
        int[] expected = new int[levels];
        try {
            RasterDetailCompiler.compile(raster, page.width(), page.height(), levels, checkpoint, (detail, tile) -> {
                var address = new RasterPageAddress(tile.tileX(), tile.tileY(), detail);
                if (!Objects.equals(details.tile(address), tile)) throw new IOException("Cartography raster detail does not match source");
                expected[detail - 1]++;
            });
        } catch (UncheckedIOException invalid) {
            throw invalid.getCause();
        }
        for (int detail = 1; detail <= levels; detail++) {
            if (details.entries(detail) != expected[detail - 1]) throw new IOException("Unreferenced cartography raster detail");
        }
    }

    private static int levels(int width, int height, boolean sparse) {
        if (!sparse) return HISTORICAL_LEVELS;
        int tiles = Math.ceilDiv(Math.max(width, height), PixelTile.SIZE);
        return Math.clamp(Integer.SIZE - Integer.numberOfLeadingZeros(tiles - 1), 1, RasterPageAddress.MAX_DETAIL);
    }

    private static int headerBytes(int levels) {
        return Long.BYTES + levels * LEVEL_BYTES;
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

}
