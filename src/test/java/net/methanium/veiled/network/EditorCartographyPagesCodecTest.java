package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.map.cartography.CartographyFixtures;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages.Layer;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages.Request;
import org.junit.jupiter.api.Test;

class EditorCartographyPagesCodecTest {
    @Test
    void headersAndDenseRasterWindowsDecodeIndependently() {
        var example = CartographyFixtures.page("base");
        var dense = IntStream.range(0, PixelTile.CELLS).map(i -> 0xFF000000 | i).toArray();
        var tiles = IntStream.range(0, 15).mapToObj(i -> PixelTile.encode(i % 8, i / 8, dense)).toList();
        var page = new MapPage(example.id(), example.displayName(), example.width(), example.height(), example.projection(),
            new MapDrawing(new PixelLayer(tiles), example.drawing().elements()), List.of(), List.of());
        var book = new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        var session = UUID.randomUUID();
        var header = new Request(session, 8, UUID.randomUUID(), Layer.ROOT, "", 0);

        var root = EditorCartographyPagesCodec.root(EditorCartographyPagesCodec.write(book, header));
        assertEquals(page.projection(), root.book().page(page.id()).projection());
        assertTrue(root.book().page(page.id()).drawing().pixels().tiles().isEmpty());
        assertEquals(tiles.size(), root.counts().get(page.id()).raster());

        int boundary = EditorCartographyPages.MAX_ROWS;
        var tail = new Request(session, 8, UUID.randomUUID(), Layer.RASTER, page.id(), boundary);
        var tailBytes = EditorCartographyPagesCodec.write(book, tail);
        assertEquals(tiles.subList(boundary, tiles.size()), EditorCartographyPagesCodec.rows(tailBytes, tail, tiles.size()));

        var first = new Request(session, 8, UUID.randomUUID(), Layer.RASTER, page.id(), 0);
        var firstBytes = EditorCartographyPagesCodec.write(book, first);
        assertTrue(firstBytes.length <= EditorCartographyPages.MAX_BYTES);
        assertEquals(tiles.subList(0, boundary), EditorCartographyPagesCodec.rows(firstBytes, first, tiles.size()));
        assertThrows(IllegalArgumentException.class, () -> EditorCartographyPagesCodec.rows(firstBytes, tail, tiles.size()));
    }
    @Test
    void largeRootsKeepAnOffWindowBaseAndFetchStablePageHeaders() {
        var example = CartographyFixtures.page("example");
        int size = CartographyLimits.PAGES + 16;
        var pages = IntStream.range(0, size).mapToObj(index -> new MapPage("page_" + index, "Page " + index,
            example.width(), example.height(), example.projection(), MapDrawing.empty(), List.of(), List.of())).toList();
        var base = pages.getLast();
        var book = new CartographyDefinition(base.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, pages);
        var session = UUID.randomUUID();

        var rootRequest = new Request(session, 8, UUID.randomUUID(), Layer.ROOT, "", 0);
        var root = EditorCartographyPagesCodec.root(EditorCartographyPagesCodec.write(book, rootRequest));
        assertEquals(size, root.total());
        assertEquals(size - 1, root.baseOrdinal());
        assertTrue(root.windowed());
        assertEquals(List.of(base), root.book().pages());

        var tail = new Request(session, 8, UUID.randomUUID(), Layer.HEADERS, "", size - 3);
        var window = EditorCartographyPagesCodec.readHeaders(EditorCartographyPagesCodec.write(book, tail));
        assertEquals(size - 3, window.first());
        assertEquals(size, window.total());
        assertEquals(pages.subList(size - 3, size), window.rows().stream().map(EditorCartographyPagesCodec.HeaderRow::page).toList());

        var match = new Request(session, 8, UUID.randomUUID(), Layer.HEADERS, "PAGE 2", 1);
        var matches = EditorCartographyPagesCodec.readHeaders(EditorCartographyPagesCodec.write(book, match));
        assertEquals(11, matches.total());
        assertEquals(20, matches.rows().getFirst().ordinal());

        var lookup = new Request(session, 8, UUID.randomUUID(), Layer.HEADER, "page_42", 0);
        assertEquals(pages.get(42), EditorCartographyPagesCodec.readHeader(EditorCartographyPagesCodec.write(book, lookup)).page());
        var missing = new Request(session, 8, UUID.randomUUID(), Layer.HEADER, "removed", 0);
        assertNull(EditorCartographyPagesCodec.readHeader(EditorCartographyPagesCodec.write(book, missing)));
    }
}
