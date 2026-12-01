package net.methanium.veiled.network.codec.cartography;

import static net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256Digest;

import io.netty.buffer.Unpooled;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.TileAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.minecraft.network.FriendlyByteBuf;

public final class CartographyCodec {
    private static final int MAGIC = 0x56434152;
    private static final int VERSION = 2;
    private static final int ROWS_PER_FRAME = 16;
    private static final int FRAME_BYTES = 128 * 1024;
    private static final int ROOT = 1;
    private static final int PAGE = 2;
    private static final int RASTER = 3;
    private static final int LABELS = 4;
    private static final int HOTSPOTS = 5;
    private static final int REGIONS = 6;

    private CartographyCodec() {}

    public static byte[] encode(CartographyDefinition book) {
        var bytes = new ByteArrayOutputStream();
        try {
            write(book, bytes, CartographyLimits.DOCUMENT_BYTES);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return bytes.toByteArray();
    }

    public static CartographyDefinition decode(byte[] bytes) {
        if (bytes.length > CartographyLimits.DOCUMENT_BYTES) throw new IllegalArgumentException("Cartography transfer exceeds its byte limit");
        try {
            return read(new ByteArrayInputStream(bytes), bytes.length);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public static boolean fitsLegacy(CartographyDefinition book) {
        if (book.pages().size() > CartographyLimits.PAGES) return false;
        for (var page : book.pages()) {
            if (page.width() > CartographyLimits.HISTORICAL_PAGE_DIMENSION
                    || page.height() > CartographyLimits.HISTORICAL_PAGE_DIMENSION
                    || page.drawing().elements().size() > CartographyLimits.ELEMENTS
                    || page.hotspots().size() > CartographyLimits.HOTSPOTS
                    || page.worldRegions().size() > CartographyLimits.WORLD_REGIONS) return false;
        }
        return true;
    }

    public static long write(CartographyDefinition book, OutputStream destination, long byteLimit) throws IOException {
        if (!fitsLegacy(book)) throw new IOException("Cartography exceeds the legacy preview format");
        CartographyValidator.requireValid(book);
        var frames = new FrameWriter(destination, byteLimit);
        frames.header();
        frames.write(ROOT, buffer -> {
            CartographyWireHeader.write(buffer, book.basePageId(), book.automaticPageSelection(), book.fallback(), book.palette());
            buffer.writeVarInt(book.pages().size());
        });
        for (var page : book.pages()) {
            var pixels = page.drawing().pixels().tiles();
            var elements = page.drawing().elements();
            frames.write(PAGE, buffer -> {
                MapPageHeader.write(buffer, page);
                buffer.writeVarInt(pixels.size());
                buffer.writeVarInt(elements.size());
                buffer.writeVarInt(page.hotspots().size());
                buffer.writeVarInt(page.worldRegions().size());
            });
            frames.rows(RASTER, pixels, PixelCodec::writeTile);
            frames.rows(LABELS, elements, MapElementCodec::write);
            frames.rows(HOTSPOTS, page.hotspots(), MapHotspotCodec::write);
            frames.rows(REGIONS, page.worldRegions(), MapWorldRegionCodec::writeRegion);
        }
        return frames.bytes;
    }

    public static CartographyDefinition read(InputStream source, long byteLimit) throws IOException {
        return read(source, byteLimit, null);
    }

    public static CartographyDefinition readVerified(InputStream source, Content expected) throws IOException {
        return read(source, expected.bytes(), expected);
    }

    private static CartographyDefinition read(InputStream source, long byteLimit, Content expected) throws IOException {
        if (byteLimit < 0) throw new IllegalArgumentException("Negative cartography byte limit");
        return withFrameStore(store -> {
            long length = copySource(source, store, byteLimit, expected);
            return readStored(store, length);
        });
    }

    public static Encoded prepare(CartographyDefinition book, long byteLimit) throws IOException {
        return withFrameStore(store -> {
            var digest = sha256Digest();
            long bytes;
            try (var output = new BufferedOutputStream(new DigestOutputStream(store.output(), digest))) {
                bytes = write(book, output, byteLimit);
            }
            return new Encoded(store, new Content(bytes, HexFormat.of().formatHex(digest.digest())));
        });
    }

    public static Encoded prepareVerified(InputStream source, Content expected) throws IOException {
        return withFrameStore(store -> {
            long length = copySource(source, store, expected.bytes(), expected);
            readStored(store, length);
            return new Encoded(store, expected);
        });
    }

    @FunctionalInterface
    private interface FrameStoreOperation<T> {
        T run(CartographyFrameStore store) throws IOException;
    }

    private static <T> T withFrameStore(FrameStoreOperation<T> operation) throws IOException {
        var store = new CartographyFrameStore();
        boolean retained = false;
        try {
            var result = operation.run(store);
            retained = true;
            return result;
        } finally {
            if (!retained) store.close();
        }
    }

    private static long copySource(InputStream source, CartographyFrameStore store, long byteLimit, Content expected) throws IOException {
        var digest = expected == null ? null : sha256Digest();
        var input = digest == null ? source : new DigestInputStream(source, digest);
        long length = 0;
        while (length < byteLimit) {
            int capacity = (int) Math.min(CartographyLimits.FRAGMENT_BYTES, byteLimit - length);
            byte[] block = input.readNBytes(capacity);
            if (block.length == 0) break;
            store.write(length, block);
            length += block.length;
        }
        if (input.read() != -1) throw new IOException("Cartography input exceeds its byte limit");
        if (expected != null && (length != expected.bytes() || !HexFormat.of().formatHex(digest.digest()).equals(expected.sha256()))) {
            throw new IOException("Cartography content integrity mismatch");
        }
        return length;
    }

    static CartographyDefinition readStored(CartographyFrameStore store, long length) throws IOException {
        var frames = new FrameReader(store, length);
        var root = frames.read(ROOT, buffer -> new Root(CartographyWireHeader.read(buffer),
            MapElementCodec.count(buffer, CartographyLimits.PAGES)));
        var pages = new ArrayList<MapPage>(root.pageCount());
        for (int i = 0; i < root.pageCount(); i++) {
            var section = frames.read(PAGE, buffer -> Section.read(buffer, length));
            var page = section.header();
            var tileIndex = new TileAddress[section.tiles()];
            long[] rasterBytes = {0};
            var tiles = frames.rows(RASTER, section.tiles(), PixelCodec::readTile, (index, tile) -> {
                var key = tile.address();
                if (index > 0 && key.compareTo(tileIndex[index - 1]) <= 0) {
                    throw new IOException("Cartography raster tiles are duplicated or out of order");
                }
                tileIndex[index] = key;
                rasterBytes[0] += tile.encodedBytes();
            });
            var labels = frames.identifiedRows(LABELS, section.labels(), MapElementCodec::read, MapElement::id);
            var hotspots = frames.identifiedRows(HOTSPOTS, section.hotspots(), MapHotspotCodec::read, MapHotspot::id);
            var regions = frames.identifiedRows(REGIONS, section.regions(), MapWorldRegionCodec::readRegion, MapWorldRegion::id);
            pages.add(new MapPage(page.id(), page.name(), page.width(), page.height(), page.projection(),
                new MapDrawing(PixelLayer.indexed(tiles, index -> tileIndex[index], rasterBytes[0], null), labels), hotspots, regions));
        }
        if (frames.input.read() != -1) throw new IOException("Trailing cartography bytes");
        var header = root.header();
        var book = new CartographyDefinition(header.basePageId(), header.automaticPageSelection(), header.fallback(), pages, header.palette());
        CartographyValidator.requireValid(book);
        store.evictDecoded();
        return book;
    }

    public static Content inspect(CartographyDefinition book, long byteLimit) throws IOException {
        var digest = sha256Digest();
        long bytes = write(book, new DigestOutputStream(OutputStream.nullOutputStream(), digest), byteLimit);
        return new Content(bytes, HexFormat.of().formatHex(digest.digest()));
    }

    public static String hash(byte[] bytes) {
        return PackageHashes.sha256(bytes);
    }

    public record Content(long bytes, String sha256) {}

    public static final class Encoded implements AutoCloseable {
        private final CartographyFrameStore store;
        private final Content content;

        private Encoded(CartographyFrameStore store, Content content) {
            this.store = store;
            this.content = content;
        }

        public Content content() {
            return content;
        }

        public byte[] read(long offset, int length) {
            if (length > CartographyLimits.FRAGMENT_BYTES) throw new IllegalArgumentException("Cartography fragment byte limit");
            Objects.checkFromIndexSize(offset, length, content.bytes());
            try {
                return store.read(offset, length);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override
        public void close() {
            store.close();
        }
    }

    private record Root(CartographyWireHeader header, int pageCount) {}

    private record Section(MapPageHeader header, int tiles, int labels, int hotspots, int regions) {
        static Section read(FriendlyByteBuf buffer, long length) {
            var header = MapPageHeader.read(buffer);
            if (header.width() > CartographyLimits.HISTORICAL_PAGE_DIMENSION
                    || header.height() > CartographyLimits.HISTORICAL_PAGE_DIMENSION) {
                throw new IllegalArgumentException("Invalid legacy cartography page dimensions");
            }
            return new Section(header,
                MapElementCodec.count(buffer, (int) Math.min(Integer.MAX_VALUE, length / 6)),
                MapElementCodec.count(buffer, CartographyLimits.ELEMENTS),
                MapElementCodec.count(buffer, CartographyLimits.HOTSPOTS),
                MapElementCodec.count(buffer, CartographyLimits.WORLD_REGIONS));
        }
    }

    @FunctionalInterface
    private interface RowWriter<T> {
        void write(FriendlyByteBuf buffer, T row);
    }

    private static final class FrameWriter {
        private final DataOutputStream output;
        private final long limit;
        private long bytes;

        FrameWriter(OutputStream output, long limit) {
            this.output = new DataOutputStream(output);
            this.limit = limit;
        }

        void header() throws IOException {
            count(2 * Integer.BYTES);
            output.writeInt(MAGIC);
            output.writeInt(VERSION);
        }

        void write(int type, Consumer<FriendlyByteBuf> encode) throws IOException {
            var buffer = new FriendlyByteBuf(Unpooled.buffer(256, FRAME_BYTES));
            try {
                buffer.writeByte(type);
                encode.accept(buffer);
                int length = buffer.readableBytes();
                count(Integer.BYTES + length);
                output.writeInt(length);
                buffer.readBytes(output, length);
            } finally {
                buffer.release();
            }
        }

        <T> void rows(int type, List<T> rows, RowWriter<T> encode) throws IOException {
            var iterator = rows.iterator();
            for (int first = 0; first < rows.size(); first += ROWS_PER_FRAME) {
                int count = Math.min(ROWS_PER_FRAME, rows.size() - first);
                write(type, buffer -> {
                    for (int i = 0; i < count; i++) encode.write(buffer, iterator.next());
                });
            }
        }

        private void count(int length) throws IOException {
            bytes = Math.addExact(bytes, length);
            if (bytes > limit) throw new IOException("Cartography output exceeds its byte limit");
        }
    }

    private static final class FrameReader {
        private final DataInputStream input;
        private final CartographyFrameStore store;
        private long position;
        private long remaining;

        FrameReader(CartographyFrameStore store, long length) throws IOException {
            this.store = store;
            input = new DataInputStream(new BufferedInputStream(store.input(0, length)));
            remaining = length;
            consume(2 * Integer.BYTES);
            if (input.readInt() != MAGIC || input.readInt() != VERSION) throw new IOException("Unsupported cartography encoding");
        }

        <T> T read(int type, Function<FriendlyByteBuf, T> decode) throws IOException {
            consume(Integer.BYTES);
            int length = input.readInt();
            if (length <= 0 || length > FRAME_BYTES) throw new IOException("Invalid cartography frame length");
            consume(length);
            byte[] bytes = new byte[length];
            input.readFully(bytes);
            return decodeFrame(type, bytes, decode);
        }

        <T> List<T> identifiedRows(int type, int count, Function<FriendlyByteBuf, T> decode,
                Function<? super T, String> identity) throws IOException {
            return rows(type, count, decode, identity, null);
        }

        <T> List<T> rows(int type, int count, Function<FriendlyByteBuf, T> decode, RowVisitor<T> visitor) throws IOException {
            return rows(type, count, decode, null, visitor);
        }

        private <T> List<T> rows(int type, int count, Function<FriendlyByteBuf, T> decode,
                Function<? super T, String> identity, RowVisitor<T> visitor) throws IOException {
            if (count == 0) return List.of();
            Map<String, Integer> positions = identity == null ? Map.of() : HashMap.newHashMap(count);
            long[] starts = new long[Math.ceilDiv(count, ROWS_PER_FRAME) + 1];
            for (int first = 0; first < count; first += ROWS_PER_FRAME) {
                int frameRows = Math.min(ROWS_PER_FRAME, count - first);
                starts[first / ROWS_PER_FRAME] = position + Integer.BYTES;
                List<T> rows = read(type, buffer -> decodeRows(frameRows, decode, buffer));
                for (int i = 0; i < frameRows; i++) {
                    T row = rows.get(i);
                    if (identity != null) positions.put(identity.apply(row), first + i);
                    if (visitor != null) visitor.visit(first + i, row);
                }
            }
            starts[starts.length - 1] = position + Integer.BYTES;
            return new StoredRows<>(store, type, count, starts, decode, identity, Map.copyOf(positions));
        }

        private void consume(int length) throws IOException {
            if (length > remaining) throw new IOException("Cartography input exceeds its byte limit");
            remaining -= length;
            position += length;
        }
    }

    @FunctionalInterface
    private interface RowVisitor<T> {
        void visit(int index, T value) throws IOException;
    }

    private static <T> List<T> decodeRows(int count, Function<FriendlyByteBuf, T> decode, FriendlyByteBuf buffer) {
        var rows = new ArrayList<T>(count);
        for (int i = 0; i < count; i++) rows.add(decode.apply(buffer));
        return rows;
    }

    private static <T> T decodeFrame(int type, byte[] bytes, Function<FriendlyByteBuf, T> decode) throws IOException {
        var buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            if (buffer.readUnsignedByte() != type) throw new IOException("Unexpected cartography frame type");
            T result = decode.apply(buffer);
            if (buffer.isReadable()) throw new IOException("Trailing cartography frame bytes");
            return result;
        } finally {
            buffer.release();
        }
    }

    private static final class StoredRows<T> extends CartographyRows<T> {
        private final CartographyFrameStore store;
        private final int type;
        private final int count;
        private final long[] starts;
        private final Function<FriendlyByteBuf, T> decode;
        private final Map<String, Integer> positions;

        StoredRows(CartographyFrameStore store, int type, int count, long[] starts, Function<FriendlyByteBuf, T> decode,
                Function<? super T, String> identity, Map<String, Integer> positions) {
            super(identity);
            this.store = store;
            this.type = type;
            this.count = count;
            this.starts = starts;
            this.decode = decode;
            this.positions = positions;
        }

        @Override
        public int size() {
            return count;
        }

        @Override protected int indexOfId(String id, int start, int end) {
            Integer index = positions.get(id);
            return index != null && index >= start && index < end ? index : -1;
        }

        @Override
        public T get(int index) {
            Objects.checkIndex(index, count);
            int page = index / ROWS_PER_FRAME;
            long offset = starts[page];
            int length = Math.toIntExact(starts[page + 1] - offset) - Integer.BYTES;
            int rows = Math.min(ROWS_PER_FRAME, count - page * ROWS_PER_FRAME);
            return store.cached(offset, length * 4 + rows * 128, () -> {
                try {
                    return decodeFrame(type, store.read(offset, length), buffer -> decodeRows(rows, decode, buffer));
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }).get(index % ROWS_PER_FRAME);
        }
    }
}
