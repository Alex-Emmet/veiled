package net.methanium.veiled.network.codec.cartography;

import static net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256Digest;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.CartographyWeight;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.minecraft.network.FriendlyByteBuf;

public final class CartographyArchive {
    public static final int FORMAT = CartographyArchiveRef.FORMAT;
    private static final int MAGIC = CartographyArchiveRef.MAGIC;
    private static final int TILE_SIDE = CartographyLimits.HISTORICAL_PAGE_DIMENSION / PixelTile.SIZE;
    static final int RECORD_BYTES = CartographyWeight.MAX_ROW_BYTES;
    private static final int SLOT_BYTES = Long.BYTES + 2 * Integer.BYTES;
    private static final int ID_SLOT_BYTES = CartographyLimits.ID_LENGTH + Integer.BYTES;

    private CartographyArchive() {}

    public interface Source extends AutoCloseable {
        void read(long offset, byte[] target, int start, int length) throws IOException;
        @Override void close();
    }

    public record Opened(CartographyDefinition document, Runnable release) implements AutoCloseable {
        @Override public void close() { release.run(); }
    }

    public static Opened openVerified(long bytes, String sha256, Source source) throws IOException {
        return openVerified(bytes, sha256, 0, source);
    }

    public static Opened openVerified(CartographyArchiveRef reference, Source source) throws IOException {
        return openVerified(reference.bytes(), reference.sha256(), reference.format(), source);
    }

    private static Opened openVerified(long bytes, String sha256, int expectedFormat, Source source) throws IOException {
        var store = new CartographyFrameStore(bytes, source);
        var document = read(store, sha256, expectedFormat, () -> {});
        return new Opened(document, store::close);
    }

    public static void write(Path target, CartographyDefinition book) throws IOException {
        write(target, book, FORMAT);
    }

    public static void write(Path target, CartographyDefinition book, int format) throws IOException {
        if (!CartographyArchiveRef.supports(format)) throw new IOException("Unsupported cartography archive format: " + format);
        if (format != CartographyArchiveRef.SPARSE_FORMAT && !CartographyCodec.fitsLegacy(book))
            throw new IOException("Cartography requires sparse archive format");
        try (var file = new RandomAccessFile(target.toFile(), "rw")) {
            file.setLength(0);
            file.writeInt(MAGIC);
            file.writeInt(format);
            file.writeInt(book.pages().size());
            writeHeader(file, bytes -> CartographyWireHeader.write(bytes, book.basePageId(),
                book.automaticPageSelection(), book.fallback(), book.palette()));
            if (format == CartographyArchiveRef.SPARSE_FORMAT) {
                CartographyArchivePageDirectory.write(file, book.pages(), (output, page) -> writePage(output, page, format));
                CartographyArchiveNavigation.writeIndexed(file, book.pages());
            } else {
                for (var page : book.pages()) writePage(file, page, format);
                CartographyArchiveNavigation.write(file, book.pages());
            }
        }
    }

    private static void writePage(RandomAccessFile file, MapPage page, int format) throws IOException {
        writeHeader(file, bytes -> MapPageHeader.write(bytes, page));
        if (format == CartographyArchiveRef.SPARSE_FORMAT) CartographyArchiveRaster.write(file, page.drawing().pixels());
        else writeHistoricalRaster(file, page.drawing().pixels());

        writeRows(file, page.drawing().elements(), MapElementCodec::write, ignored -> 0, MapElement::id);
        writeRows(file, page.hotspots(), MapHotspotCodec::write, ignored -> 0, MapHotspot::id);
        writeRows(file, page.worldRegions(), MapWorldRegionCodec::writeRegion, ignored -> 0, MapWorldRegion::id);
        if (format >= CartographyArchiveRef.INDEXED_FORMAT) {
            CartographyArchiveOverlayIndex.write(file, page);
            CartographyArchiveRasterDetails.write(file, page, format == CartographyArchiveRef.SPARSE_FORMAT);
        }
    }

    private static void writeHistoricalRaster(RandomAccessFile file, PixelLayer raster) throws IOException {
        file.writeLong(raster.encodedBytes());
        long directory = file.getFilePointer();
        file.seek(directory + (TILE_SIDE + 1) * Integer.BYTES);
        int[] starts = new int[TILE_SIDE + 1];
        writeRows(file, raster.tiles(), PixelCodec::writeTile, tile -> {
            starts[tile.tileY() + 1]++;
            return tile.tileY() * TILE_SIDE + tile.tileX();
        }, null);
        long afterRaster = file.getFilePointer();
        file.seek(directory);
        for (int y = 1; y < starts.length; y++) starts[y] += starts[y - 1];
        for (int start : starts) file.writeInt(start);
        file.seek(afterRaster);
    }

    private static void writeHeader(RandomAccessFile file, Consumer<FriendlyByteBuf> encode) throws IOException {
        byte[] data = encode(encode);
        file.writeInt(data.length);
        file.write(data);
    }

    private static <T> void writeRows(RandomAccessFile file, List<T> rows, RowWriter<T> encode,
            ToIntFunction<T> key, Function<T, String> identity) throws IOException {
        long start = file.getFilePointer();
        file.writeLong(0);
        file.writeInt(rows.size());
        long nextSlot = file.getFilePointer();
        long identityDirectory = nextSlot + (long) rows.size() * SLOT_BYTES;
        var identities = identity == null ? null : new TreeMap<String, Integer>();
        file.seek(identityDirectory + (identity == null ? 0 : (long) rows.size() * ID_SLOT_BYTES));
        int ordinal = 0;
        for (T row : rows) {
            if (identities != null) {
                String id = identity.apply(row);
                if (!CartographyValidator.validId(id) || identities.put(id, ordinal) != null) {
                    throw new IOException("Invalid or duplicate cartography row identity");
                }
                ordinal++;
            }
            byte[] data = encode(bytes -> encode.write(bytes, row));
            long offset = file.getFilePointer();
            file.write(data);
            file.seek(nextSlot);
            file.writeLong(offset);
            file.writeInt(data.length);
            file.writeInt(key.applyAsInt(row));
            nextSlot += SLOT_BYTES;
            file.seek(offset + data.length);
        }
        long end = file.getFilePointer();
        if (identities != null) {
            file.seek(identityDirectory);
            for (var row : identities.entrySet()) {
                byte[] id = row.getKey().getBytes(StandardCharsets.US_ASCII);
                file.write(id);
                file.write(new byte[CartographyLimits.ID_LENGTH - id.length]);
                file.writeInt(row.getValue());
            }
        }
        file.seek(start);
        file.writeLong(end);
        file.seek(end);
    }

    public static CartographyDefinition read(Path path, long bytes, String sha256) throws IOException {
        return openVerified(path, bytes, sha256, 0).document();
    }

    public static CartographyDefinition read(Path path, CartographyArchiveRef reference) throws IOException {
        return openVerified(path, reference).document();
    }

    public static Opened openVerified(Path path, CartographyArchiveRef reference) throws IOException {
        return openVerified(path, reference.bytes(), reference.sha256(), reference.format());
    }

    private static Opened openVerified(Path path, long bytes, String sha256, int expectedFormat) throws IOException {
        return openVerified(path, bytes, sha256, expectedFormat, ignored -> {});
    }

    public static Opened openVerified(Path path, CartographyArchiveRef reference,
            java.util.function.Consumer<java.util.concurrent.CompletableFuture<Void>> failedOpenRelease) throws IOException {
        return openVerified(path, reference.bytes(), reference.sha256(), reference.format(), failedOpenRelease);
    }

    private static Opened openVerified(Path path, long bytes, String sha256, int expectedFormat,
            java.util.function.Consumer<java.util.concurrent.CompletableFuture<Void>> failedOpenRelease) throws IOException {
        var store = new CartographyFrameStore(path);
        var document = read(store, sha256, expectedFormat, () -> {
            if (store.length() != bytes) throw new IOException("Cartography archive length mismatch");
            var digest = sha256Digest();
            try (var input = new DigestInputStream(store.input(0, bytes), digest)) {
                input.transferTo(java.io.OutputStream.nullOutputStream());
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(sha256)) throw new IOException("Cartography archive digest mismatch");
        }, failedOpenRelease);
        return new Opened(document, store::close);
    }

    public static CartographyDefinition read(InputStream input, long bytes, String sha256) throws IOException {
        return openVerified(input, bytes, sha256, 0).document();
    }

    public static CartographyDefinition read(InputStream input, CartographyArchiveRef reference) throws IOException {
        return openVerified(input, reference).document();
    }

    public static Opened openVerified(InputStream input, CartographyArchiveRef reference) throws IOException {
        return openVerified(input, reference.bytes(), reference.sha256(), reference.format());
    }

    private static Opened openVerified(InputStream input, long bytes, String sha256, int expectedFormat) throws IOException {
        var digest = sha256Digest();
        var source = new DigestInputStream(input, digest);
        var store = new CartographyFrameStore();
        var document = read(store, sha256, expectedFormat, () -> {
            long offset = 0;
            while (offset < bytes) {
                var block = source.readNBytes((int) Math.min(bytes - offset, CartographyLimits.FRAGMENT_BYTES));
                if (block.length == 0) throw new IOException("Incomplete cartography archive");
                store.write(offset, block);
                offset += block.length;
            }
            if (source.read() != -1 || !HexFormat.of().formatHex(digest.digest()).equals(sha256)) {
                throw new IOException("Cartography archive digest mismatch");
            }
        });
        return new Opened(document, store::close);
    }

    public static String contentHash(CartographyDefinition book) {
        return book.indexedPages() instanceof CartographyArchiveNavigation indexed ? indexed.sha256() : null;
    }

    private static CartographyDefinition read(CartographyFrameStore store, String sha256, int expectedFormat, Verify verify) throws IOException {
        return read(store, sha256, expectedFormat, verify, ignored -> {});
    }

    private static CartographyDefinition read(CartographyFrameStore store, String sha256, int expectedFormat, Verify verify,
            java.util.function.Consumer<java.util.concurrent.CompletableFuture<Void>> failedOpenRelease) throws IOException {
        try {
            verify.run();
            var reader = new Reader(store, store.length());
            var header = reader.read(3 * Integer.BYTES);
            if (header.getInt() != MAGIC) throw new IOException("Invalid cartography archive signature");
            int format = header.getInt();
            if (!CartographyArchiveRef.supports(format)) throw new IOException("Unsupported cartography archive format: " + format);
            if (expectedFormat != 0 && format != expectedFormat) throw new IOException("Cartography archive format differs from its reference");
            int count = header.getInt();
            boolean sparse = format == CartographyArchiveRef.SPARSE_FORMAT;
            if (count < 1 || !sparse && count > CartographyLimits.PAGES) throw new IOException("Invalid cartography page count");

            var root = reader.header(CartographyWireHeader::read);
            CartographyArchiveNavigation indexed;
            if (sparse) {
                var directory = new CartographyArchivePageDirectory(store, reader.position, reader.length, count,
                    (first, end) -> {
                        var pageReader = new Reader(store, end);
                        pageReader.position = first;
                        var page = pageReader.page(format);
                        if (pageReader.position != end) throw new IOException("Trailing cartography page bytes");
                        return page;
                    });
                indexed = new CartographyArchiveNavigation(store, directory, reader.length, sha256);
            } else {
                var pages = new ArrayList<MapPage>(count);
                for (int page = 0; page < count; page++) pages.add(reader.page(format));
                indexed = new CartographyArchiveNavigation(store, reader.position, reader.length, pages, sha256);
            }
            return new CartographyDefinition(root.basePageId(), root.automaticPageSelection(), root.fallback(), indexed, root.palette());
        } catch (IOException | RuntimeException | Error failure) {
            try {
                store.close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
                failedOpenRelease.accept(net.methanium.veiled.map.cartography.model.CartographyReadLease
                    .retireBacking("Unopened cartography archive", store));
            }
            throw failure;
        }
    }

    public static void validateDerived(CartographyDefinition book, Runnable checkpoint) throws IOException {
        if (book == null) return;
        for (var page : book.pages()) {
            checkpoint.run();
            CartographyArchiveRasterDetails.validate(page, checkpoint);
            if (page.drawing().elements() instanceof Rows<?> labels && labels.bounds != null
                    && page.hotspots() instanceof Rows<?> hotspots && hotspots.bounds != null) {
                CartographyArchiveOverlayIndex.verify(page, labels.bounds, hotspots.bounds);
            }
        }
    }

    private static final class Reader {
        private final CartographyFrameStore store;
        private final long length;
        private long position;

        Reader(CartographyFrameStore store, long length) {
            this.store = store;
            this.length = length;
        }

        ByteBuffer read(int bytes) throws IOException {
            if (bytes <= 0 || bytes > length - position) throw new IOException("Invalid cartography archive bounds");
            var data = ByteBuffer.wrap(store.read(position, bytes));
            position += bytes;
            return data;
        }

        <T> T header(Function<FriendlyByteBuf, T> decode) throws IOException {
            int bytes = read(Integer.BYTES).getInt();
            if (bytes > RECORD_BYTES) throw new IOException("Cartography archive header exceeds its byte limit");
            return decode(read(bytes).array(), decode);
        }

        MapPage page(int format) throws IOException {
            boolean sparse = format == CartographyArchiveRef.SPARSE_FORMAT;
            var header = header(bytes -> MapPageHeader.read(bytes,
                sparse ? CartographyLimits.PAGE_DIMENSION : CartographyLimits.HISTORICAL_PAGE_DIMENSION));
            var raster = raster(header, sparse);
            var elements = rows(sparse ? Integer.MAX_VALUE : CartographyLimits.ELEMENTS, MapElementCodec::read, MapElement::id);
            var hotspots = rows(sparse ? Integer.MAX_VALUE : CartographyLimits.HOTSPOTS, MapHotspotCodec::read, MapHotspot::id);
            var regions = rows(sparse ? Integer.MAX_VALUE : CartographyLimits.WORLD_REGIONS, MapWorldRegionCodec::readRegion, MapWorldRegion::id);
            PixelLayer.DetailIndex details = null;
            if (format >= CartographyArchiveRef.INDEXED_FORMAT) {
                var overlay = CartographyArchiveOverlayIndex.read(store, position, length, elements.size(), hotspots.size());
                elements.bounds = overlay.labels();
                hotspots.bounds = overlay.hotspots();
                var derived = CartographyArchiveRasterDetails.read(store, overlay.nextOffset(), length,
                    header.width(), header.height(), sparse);
                details = derived.index();
                position = derived.nextOffset();
            }
            var pixels = raster.apply(details);
            return new MapPage(header.id(), header.name(), header.width(), header.height(), header.projection(),
                new MapDrawing(pixels, elements), hotspots, regions);
        }

        private Function<PixelLayer.DetailIndex, PixelLayer> raster(MapPageHeader header, boolean sparse) throws IOException {
            if (sparse) {
                var raster = CartographyArchiveRaster.read(store, position, length, header.width(), header.height());
                position = raster.end();
                return raster::layer;
            }
            var rasterHeader = read(Long.BYTES + (TILE_SIDE + 1) * Integer.BYTES);
            long rasterBytes = rasterHeader.getLong();
            int[] starts = new int[TILE_SIDE + 1];
            rasterHeader.asIntBuffer().get(starts);
            var tiles = rows(TILE_SIDE * TILE_SIDE, PixelCodec::readTile, null);
            return details -> PixelLayer.indexed(tiles, starts, tiles::key, rasterBytes, details);
        }

        <T> Rows<T> rows(int maximum, Function<FriendlyByteBuf, T> decode, Function<T, String> identity) throws IOException {
            var section = read(Long.BYTES + Integer.BYTES);
            long end = section.getLong();
            int count = section.getInt();
            long start = position;
            long identityDirectory = start + (long) count * SLOT_BYTES;
            long dataStart = identityDirectory + (identity == null ? 0 : (long) count * ID_SLOT_BYTES);
            if (count < 0 || count > maximum || end < dataStart || end > length
                    || count == 0 && end != dataStart || count > 0 && end - dataStart < count) {
                throw new IOException("Invalid cartography archive row section");
            }
            position = end;
            return new Rows<>(store, count, start, identityDirectory, dataStart, end, decode, identity);
        }
    }

    private static final class Rows<T> extends CartographyRows<T> {
        private final CartographyFrameStore store;
        private final int count;
        private final long directory;
        private final long identityDirectory;
        private final long data;
        private final long end;
        private final Function<FriendlyByteBuf, T> decode;
        private final Function<T, String> identity;
        private CartographyArchiveOverlayIndex bounds;

        Rows(CartographyFrameStore store, int count, long directory, long identityDirectory, long data, long end,
                Function<FriendlyByteBuf, T> decode, Function<T, String> identity) {
            super(identity);
            this.store = store;
            this.count = count;
            this.directory = directory;
            this.identityDirectory = identityDirectory;
            this.data = data;
            this.end = end;
            this.decode = decode;
            this.identity = identity;
        }

        @Override public CartographyWeight accountingWeight() {
            return new CartographyWeight(end - data, count,
                Math.multiplyExact(count, (long) CartographyLimits.POLYGON_VERTICES));
        }

        @Override public int size() {
            return count;
        }

        @Override public int nextWithin(int offset, Bounds region) {
            return nextWithin(offset, size(), region);
        }

        @Override public int nextWithin(int offset, int end, Bounds region) {
            return bounds == null ? Math.min(offset, end) : bounds.nextWithin(offset, end, region);
        }

        private ByteBuffer slot(int index) throws IOException {
            return ByteBuffer.wrap(store.read(directory + (long) Objects.checkIndex(index, count) * SLOT_BYTES, SLOT_BYTES));
        }

        int key(int index) {
            try {
                return slot(index).getInt(Long.BYTES + Integer.BYTES);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override protected int indexOfId(String id, int start, int end) {
            if (identity == null) return super.indexOfId(id, start, end);
            int left = 0;
            int right = count - 1;
            try {
                while (left <= right) {
                    int middle = (left + right) >>> 1;
                    byte[] entry = store.read(identityDirectory + (long) middle * ID_SLOT_BYTES, ID_SLOT_BYTES);
                    int length = 0;
                    while (length < CartographyLimits.ID_LENGTH && entry[length] != 0) length++;
                    String indexed = new String(entry, 0, length, StandardCharsets.US_ASCII);
                    int order = indexed.compareTo(id);
                    if (order < 0) left = middle + 1;
                    else if (order > 0) right = middle - 1;
                    else {
                        int ordinal = ByteBuffer.wrap(entry).getInt(CartographyLimits.ID_LENGTH);
                        if (!id.equals(identity.apply(get(ordinal)))) throw new IOException("Cartography row differs from its identity index");
                        return ordinal >= start && ordinal < end ? ordinal : -1;
                    }
                }
                return -1;
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override public T get(int index) {
            try {
                var slot = slot(index);
                long offset = slot.getLong();
                int length = slot.getInt();
                int key = slot.getInt();
                if (offset < data || offset >= end || length <= 0 || length > RECORD_BYTES || length > end - offset) {
                    throw new IOException("Invalid cartography archive row bounds");
                }
                return store.cachedRow(offset, length * 4 + 128, () -> {
                    var row = decode(store.read(offset, length), decode);
                    if (row instanceof PixelTile tile && key != tile.tileY() * TILE_SIDE + tile.tileX())
                        throw new IOException("Cartography tile differs from its index key");
                    return row;
                });
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    static byte[] encode(Consumer<FriendlyByteBuf> encode) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer(128, RECORD_BYTES));
        try {
            encode.accept(buffer);
            byte[] data = new byte[buffer.readableBytes()];
            buffer.readBytes(data);
            return data;
        } finally {
            buffer.release();
        }
    }

    static <T> T decode(byte[] data, Function<FriendlyByteBuf, T> decode) throws IOException {
        var buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
        try {
            T value = decode.apply(buffer);
            if (buffer.isReadable()) throw new IOException("Trailing cartography archive record bytes");
            return value;
        } catch (RuntimeException malformed) {
            throw new IOException("Malformed cartography archive record", malformed);
        } finally {
            buffer.release();
        }
    }

    @FunctionalInterface
    private interface RowWriter<T> {
        void write(FriendlyByteBuf bytes, T row);
    }

    @FunctionalInterface
    private interface Verify {
        void run() throws IOException;
    }
}
