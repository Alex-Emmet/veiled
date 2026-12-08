package net.methanium.veiled.network.codec.cartography;

import static net.methanium.veiled.network.codec.cartography.CartographyPayloadBuffer.encodeEditor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages.Layer;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages.Request;
import net.minecraft.network.FriendlyByteBuf;

public final class EditorCartographyPagesCodec {
    public record Counts(int raster, int labels, int links, int regions) {
        public int size(Layer layer) {
            return switch (layer) {
                case RASTER -> raster;
                case LABELS -> labels;
                case LINKS -> links;
                case REGIONS -> regions;
                case ROOT, METADATA, VIEWPORT, HEADERS, HEADER -> 0;
            };
        }
    }

    public static final int HEADER_WINDOW = CartographyLimits.PAGE_HEADER_WINDOW;
    private static final int MAX_ROOT_HEADERS = CartographyLimits.PAGES;

    public record HeaderRow(int ordinal, MapPage page, Counts counts) {}
    public record HeaderWindow(int first, int total, List<HeaderRow> rows) {
        public HeaderWindow {
            rows = List.copyOf(rows);
            if (first < 0 || first > total || rows.size() > total - first)
                throw new IllegalArgumentException("Invalid cartography header window");
        }
    }

    public record Root(CartographyDefinition book, Map<String, Counts> counts, int total, int baseOrdinal) {
        public boolean windowed() { return total > book.pages().size(); }
    }

    private EditorCartographyPagesCodec() {}

    public record Metadata(Set<String> invalidPages) {}

    public static byte[] metadata(CartographyDefinition book, Request request,
            Function<List<String>, Set<String>> invalid) {
        var scope = book.pages().size() <= MAX_ROOT_HEADERS
            ? book.pages().stream().map(MapPage::id).toList()
            : headerWindow(book, request.page(), request.offset()).rows().stream().map(row -> row.page().id()).toList();
        return encodeEditor(out -> {
            out.writeVarLong(0); // Reserved slot for the former JSON size.
            out.writeByteArray(LiveMapPagesCodec.writeDiagnostics(invalid.apply(scope), MAX_ROOT_HEADERS));
        });
    }

    public static Metadata readMetadata(byte[] bytes) {
        return decode(bytes, in -> {
            if (in.readVarLong() < 0) throw new IllegalArgumentException("Invalid editor cartography metadata");
            return new Metadata(LiveMapPagesCodec.readDiagnostics(in.readByteArray(EditorCartographyPages.MAX_BYTES), MAX_ROOT_HEADERS));
        });
    }

    public static byte[] write(CartographyDefinition book, Request request) {
        if (request.layer() == Layer.ROOT) return encodeEditor(out -> writeRoot(out, book));
        if (request.layer() == Layer.HEADERS) return headers(book, request.page(), request.offset());
        var page = book.page(request.page());
        if (request.layer() == Layer.HEADER)
            return encodeEditor(out -> writeHeader(out, page == null ? null : headerRow(book, page)));
        if (page == null) throw new IllegalArgumentException("Unknown cartography page");
        if (request.viewport() != null) return LiveMapPagesCodec.raster(page, request.viewport());
        int first = request.offset();
        return encodeEditor(out -> {
            switch (request.layer()) {
                case RASTER -> rows(out, page.drawing().pixels().tiles(), first, PixelCodec::writeTile);
                case LABELS -> rows(out, page.drawing().elements(), first, MapElementCodec::write);
                case LINKS -> rows(out, page.hotspots(), first, MapHotspotCodec::write);
                case REGIONS -> rows(out, page.worldRegions(), first, MapWorldRegionCodec::writeRegion);
                case ROOT, METADATA, VIEWPORT, HEADERS, HEADER -> throw new AssertionError();
            }
        });
    }

    private static <T> void rows(FriendlyByteBuf out, List<T> rows, int first,
            java.util.function.BiConsumer<FriendlyByteBuf, T> write) {
        if (first >= rows.size()) throw new IllegalArgumentException("Invalid cartography row cursor");
        int end = first + Math.min(rows.size() - first, EditorCartographyPages.MAX_ROWS);
        out.writeVarInt(end - first);
        for (int i = first; i < end; i++) write.accept(out, rows.get(i));
    }

    private static Counts counts(MapPage page) {
        return new Counts(page.drawing().pixels().tiles().size(), page.drawing().elements().size(),
            page.hotspots().size(), page.worldRegions().size());
    }

    private static void writeCounts(FriendlyByteBuf out, Counts counts) {
        out.writeVarInt(counts.raster()).writeVarInt(counts.labels()).writeVarInt(counts.links()).writeVarInt(counts.regions());
    }

    private static Counts readCounts(FriendlyByteBuf in) {
        return new Counts(MapElementCodec.count(in, Integer.MAX_VALUE), MapElementCodec.count(in, Integer.MAX_VALUE),
            MapElementCodec.count(in, Integer.MAX_VALUE), MapElementCodec.count(in, Integer.MAX_VALUE));
    }

    private static MapPage readPage(FriendlyByteBuf in) {
        var page = MapPageHeader.read(in);
        if (!CartographyValidator.validId(page.id()) || page.width() < 1 || page.height() < 1
                || !CartographyValidator.validProjection(page.projection())) {
            throw new IllegalArgumentException("Invalid editor cartography page");
        }
        return new MapPage(page.id(), page.name(), page.width(), page.height(), page.projection(), MapDrawing.empty(), List.of(), List.of());
    }

    private static void writeRoot(FriendlyByteBuf out, CartographyDefinition book) {
        if (book.pages().size() <= MAX_ROOT_HEADERS) {
            CartographyWireHeader.writePages(out, book, page -> writeCounts(out, counts(page)));
        } else {
            CartographyWireHeader.write(out, book.basePageId(), book.automaticPageSelection(), book.fallback(), book.palette());
            out.writeVarInt(0);
            out.writeVarInt(book.pages().size());
            writeHeader(out, headerRow(book, book.page(book.basePageId())));
        }
    }

    public static Root root(byte[] bytes) {
        return decode(bytes, in -> {
            var header = CartographyWireHeader.read(in);
            int size = MapElementCodec.count(in, MAX_ROOT_HEADERS);
            if (size == 0) {
                int total = MapElementCodec.count(in, Integer.MAX_VALUE);
                var base = readHeader(in);
                if (total <= MAX_ROOT_HEADERS || base == null || base.ordinal() >= total
                        || !base.page().id().equals(header.basePageId())) {
                    throw new IllegalArgumentException("Invalid editor cartography root window");
                }
                return new Root(new CartographyDefinition(header.basePageId(), header.automaticPageSelection(), header.fallback(),
                    List.of(base.page()), header.palette()), Map.of(base.page().id(), base.counts()), total, base.ordinal());
            }

            var pages = new ArrayList<MapPage>(size);
            var counts = new LinkedHashMap<String, Counts>();
            int base = -1;
            for (int i = 0; i < size; i++) {
                var page = readPage(in);
                if (counts.putIfAbsent(page.id(), readCounts(in)) != null)
                    throw new IllegalArgumentException("Duplicate cartography page");
                if (page.id().equals(header.basePageId())) base = i;
                pages.add(page);
            }
            if (base < 0) throw new IllegalArgumentException("Missing editor cartography base page");
            return new Root(new CartographyDefinition(header.basePageId(), header.automaticPageSelection(), header.fallback(), pages, header.palette()),
                Map.copyOf(counts), size, base);
        });
    }

    private static byte[] headers(CartographyDefinition book, String search, int offset) {
        var window = headerWindow(book, search, offset);
        return encodeEditor(out -> writeHeaders(out, window));
    }

    static HeaderWindow headerWindow(CartographyDefinition book, String search, int offset) {
        var rows = new ArrayList<HeaderRow>();
        int total = book.pages().size();
        int first = Math.clamp(offset, 0, total);
        if (search.isEmpty()) {
            for (var page : book.indexedPages().window(first, HEADER_WINDOW)) rows.add(headerRow(book, page));
        } else {
            String needle = search.toLowerCase(Locale.ROOT);
            int matches = 0;
            for (int ordinal = 0; ordinal < total; ordinal++) {
                if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                var page = book.pages().get(ordinal);
                if (page.displayName().toLowerCase(Locale.ROOT).contains(needle)
                        && matches++ >= offset && rows.size() < HEADER_WINDOW) rows.add(new HeaderRow(ordinal, page, counts(page)));
            }
            total = matches;
            first = Math.min(offset, total);
        }
        return new HeaderWindow(first, total, rows);
    }

    static void writeHeaders(FriendlyByteBuf out, HeaderWindow window) {
        out.writeVarInt(window.first()).writeVarInt(window.total()).writeVarInt(window.rows().size());
        window.rows().forEach(row -> writeHeader(out, row));
    }

    public static HeaderWindow readHeaders(byte[] bytes) {
        return decode(bytes, EditorCartographyPagesCodec::readHeaders);
    }

    static HeaderWindow readHeaders(FriendlyByteBuf in) {
        int first = in.readVarInt(), total = in.readVarInt();
        int count = MapElementCodec.count(in, HEADER_WINDOW);
        var rows = new ArrayList<HeaderRow>(count);
        int previous = -1;
        for (int index = 0; index < count; index++) {
            var row = readHeader(in);
            if (row == null || row.ordinal() <= previous)
                throw new IllegalArgumentException("Invalid cartography page window order");
            previous = row.ordinal();
            rows.add(row);
        }
        return new HeaderWindow(first, total, rows);
    }

    static HeaderRow headerRow(CartographyDefinition book, MapPage page) {
        return new HeaderRow(book.indexedPages().pageOrdinal(page.id()), page, counts(page));
    }

    static void writeHeader(FriendlyByteBuf out, HeaderRow row) {
        out.writeBoolean(row != null);
        if (row == null) return;
        out.writeVarInt(row.ordinal());
        MapPageHeader.write(out, row.page());
        writeCounts(out, row.counts());
    }

    public static HeaderRow readHeader(byte[] bytes) {
        return decode(bytes, EditorCartographyPagesCodec::readHeader);
    }

    static HeaderRow readHeader(FriendlyByteBuf in) {
        if (!in.readBoolean()) return null;
        int ordinal = MapElementCodec.count(in, Integer.MAX_VALUE);
        return new HeaderRow(ordinal, readPage(in), readCounts(in));
    }

    public static List<?> rows(byte[] bytes, Request request, int total) {
        return decode(bytes, in -> switch (request.layer()) {
            case RASTER -> rows(in, request.offset(), total, PixelCodec::readTile);
            case LABELS -> rows(in, request.offset(), total, MapElementCodec::read);
            case LINKS -> rows(in, request.offset(), total, MapHotspotCodec::read);
            case REGIONS -> rows(in, request.offset(), total, MapWorldRegionCodec::readRegion);
            case ROOT, METADATA, VIEWPORT, HEADERS, HEADER -> throw new IllegalArgumentException("Editor cartography metadata has no rows");
        });
    }

    private static <T> List<T> rows(FriendlyByteBuf in, int offset, int total, Function<FriendlyByteBuf, T> read) {
        int count = MapElementCodec.count(in, EditorCartographyPages.MAX_ROWS);
        if (count == 0 || count != Math.min(EditorCartographyPages.MAX_ROWS, total - offset)) {
            throw new IllegalArgumentException("Invalid editor cartography row count");
        }
        var rows = new ArrayList<T>(count);
        for (int i = 0; i < count; i++) rows.add(read.apply(in));
        return List.copyOf(rows);
    }


    private static <T> T decode(byte[] bytes, Function<FriendlyByteBuf, T> read) {
        return CartographyPayloadBuffer.decode(bytes, "Trailing editor cartography data", read);
    }
}
