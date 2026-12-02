package net.methanium.veiled.network.codec.cartography;

import static net.methanium.veiled.network.codec.cartography.CartographyPayloadBuffer.encodeEditor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
                case ROOT, METADATA, VIEWPORT -> 0;
            };
        }
    }

    public record Root(CartographyDefinition book, Map<String, Counts> counts) {}

    private EditorCartographyPagesCodec() {}

    public record Metadata(Set<String> invalidPages) {}

    public static byte[] metadata(CartographyDefinition book) {
        return encodeEditor(out -> {
            out.writeVarLong(0); // Reserved slot for the former JSON size.
            out.writeByteArray(LiveMapPagesCodec.diagnostics(book));
        });
    }

    public static Metadata readMetadata(byte[] bytes) {
        return decode(bytes, in -> {
            if (in.readVarLong() < 0) throw new IllegalArgumentException("Invalid editor cartography metadata");
            return new Metadata(LiveMapPagesCodec.readDiagnostics(in.readByteArray(EditorCartographyPages.MAX_BYTES)));
        });
    }

    public static byte[] write(CartographyDefinition book, Request request) {
        if (request.layer() == Layer.ROOT) return encodeEditor(out -> writeRoot(out, book));
        var page = book.page(request.page());
        if (page == null) throw new IllegalArgumentException("Unknown cartography page");
        if (request.viewport() != null) return LiveMapPagesCodec.raster(page, request.viewport());
        int first = request.offset();
        return encodeEditor(out -> {
            switch (request.layer()) {
                case RASTER -> rows(out, page.drawing().pixels().tiles(), first, PixelCodec::writeTile);
                case LABELS -> rows(out, page.drawing().elements(), first, MapElementCodec::write);
                case LINKS -> rows(out, page.hotspots(), first, MapHotspotCodec::write);
                case REGIONS -> rows(out, page.worldRegions(), first, MapWorldRegionCodec::writeRegion);
                case ROOT, METADATA, VIEWPORT -> throw new AssertionError();
            }
        });
    }

    private static <T> void rows(FriendlyByteBuf out, List<T> rows, int first,
            java.util.function.BiConsumer<FriendlyByteBuf, T> write) {
        if (first >= rows.size()) throw new IllegalArgumentException("Invalid cartography row cursor");
        int end = Math.min(rows.size(), first + EditorCartographyPages.MAX_ROWS);
        out.writeVarInt(end - first);
        for (int i = first; i < end; i++) write.accept(out, rows.get(i));
    }

    private static void writeRoot(FriendlyByteBuf out, CartographyDefinition book) {
        CartographyWireHeader.writePages(out, book, page -> {
            out.writeVarInt(page.drawing().pixels().tiles().size());
            out.writeVarInt(page.drawing().elements().size());
            out.writeVarInt(page.hotspots().size());
            out.writeVarInt(page.worldRegions().size());
        });
    }

    public static Root root(byte[] bytes) {
        return decode(bytes, in -> {
            var header = CartographyWireHeader.read(in);
            int size = MapElementCodec.count(in, CartographyLimits.PAGES);
            var pages = new ArrayList<MapPage>(size);
            var counts = new LinkedHashMap<String, Counts>();
            for (int i = 0; i < size; i++) {
                var page = MapPageHeader.read(in);
                if (!CartographyValidator.validId(page.id()) || page.width() < 1 || page.height() < 1
                        || !CartographyValidator.validProjection(page.projection())) {
                    throw new IllegalArgumentException("Invalid editor cartography page");
                }
                var count = new Counts(MapElementCodec.count(in, Layer.RASTER.limit()),
                    MapElementCodec.count(in, Layer.LABELS.limit()), MapElementCodec.count(in, Layer.LINKS.limit()),
                    MapElementCodec.count(in, Layer.REGIONS.limit()));
                if (counts.putIfAbsent(page.id(), count) != null) throw new IllegalArgumentException("Duplicate cartography page");
                pages.add(new MapPage(page.id(), page.name(), page.width(), page.height(), page.projection(), MapDrawing.empty(), List.of(), List.of()));
            }
            if (!counts.containsKey(header.basePageId())) throw new IllegalArgumentException("Missing editor cartography base page");
            return new Root(new CartographyDefinition(header.basePageId(), header.automaticPageSelection(), header.fallback(), pages, header.palette()),
                Map.copyOf(counts));
        });
    }

    public static List<?> rows(byte[] bytes, Request request, int total) {
        return decode(bytes, in -> switch (request.layer()) {
            case RASTER -> rows(in, request.offset(), total, PixelCodec::readTile);
            case LABELS -> rows(in, request.offset(), total, MapElementCodec::read);
            case LINKS -> rows(in, request.offset(), total, MapHotspotCodec::read);
            case REGIONS -> rows(in, request.offset(), total, MapWorldRegionCodec::readRegion);
            case ROOT, METADATA, VIEWPORT -> throw new IllegalArgumentException("Editor cartography metadata has no rows");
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
