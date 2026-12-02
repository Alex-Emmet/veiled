package net.methanium.veiled.client.cartography;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.stream.IntStream;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.codec.cartography.MapPaletteCodec;
import net.methanium.veiled.network.codec.cartography.MapProjectionCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Header;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Headers;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class LiveMapHeaderWindowTest {
    @Test
    void rootCarriesBoundedHeadersAndAnOffWindowBase() {
        var book = map();
        var root = LiveMapPagesCodec.readRoot(LiveMapPagesCodec.root(book));
        assertEquals(book.pages().size(), root.initial().total());
        assertEquals(EditorCartographyPagesCodec.HEADER_WINDOW, root.initial().rows().size());
        assertNotNull(root.book().page(book.basePageId()));
        assertNull(root.book().page("p40"));

        var query = new Header("p40");
        var target = EditorCartographyPagesCodec.readHeader(LiveMapPagesCodec.header(book, query));
        assertEquals(40, target.ordinal());
        assertEquals(query.id(), target.page().id());
        assertNull(EditorCartographyPagesCodec.readHeader(LiveMapPagesCodec.header(book, new Header("removed"))));
    }

    @Test
    void scrollingSupersedesOldWindowsAndKeepsTheStableTargetAvailable() {
        var book = map();
        var headers = new ClientLiveMapHeaders(LiveMapPagesCodec.readRoot(LiveMapPagesCodec.root(book)));
        assertEquals(List.of("p3", "p4", "p5"), headers.window("", 3, 3).rows().stream()
            .map(row -> row.page().id()).toList());
        assertNull(headers.next());

        headers.window("", 29, 4);
        var earlier = (Headers) headers.next();
        headers.window("", 45, 4);
        var current = (Headers) headers.next();
        assertFalse(headers.accept(earlier, EditorCartographyPagesCodec.readHeaders(LiveMapPagesCodec.headers(book, earlier))));
        assertTrue(headers.accept(current, EditorCartographyPagesCodec.readHeaders(LiveMapPagesCodec.headers(book, current))));
        var window = headers.window("", 46, 3);
        assertEquals(List.of(46, 47, 48), window.rows().stream().map(row -> row.ordinal()).toList());

        headers.request("p40");
        var target = (Header) headers.next();
        assertTrue(headers.accept(target, EditorCartographyPagesCodec.readHeader(LiveMapPagesCodec.header(book, target))));
        assertEquals("p40", headers.page("p40").id());
        assertNull(headers.next());
    }

    @Test
    void filteredHeadersAreOrderedAndTheOlderRootStillDecodes() {
        var book = map();
        var query = new Headers("Page 7", 1);
        var results = EditorCartographyPagesCodec.readHeaders(LiveMapPagesCodec.headers(book, query));
        assertEquals(11, results.total());
        assertEquals(IntStream.range(70, 80).boxed().toList(), results.rows().stream().map(row -> row.ordinal()).toList());

        var old = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var page = book.page(book.basePageId());
            old.writeUtf(page.id()).writeBoolean(book.automaticPageSelection());
            old.writeEnum(book.fallback());
            MapPaletteCodec.write(old, book.palette());
            old.writeVarInt(1).writeUtf(page.id()).writeUtf(page.displayName()).writeVarInt(64).writeVarInt(64);
            MapProjectionCodec.write(old, page.projection());
            old.writeVarInt(7);
            byte[] bytes = new byte[old.readableBytes()];
            old.readBytes(bytes);

            var root = LiveMapPagesCodec.readRoot(bytes);
            assertEquals(1, root.initial().total());
            assertEquals(page.id(), root.book().basePageId());
            assertEquals(7, root.outgoing().get(page.id()));
        } finally {
            old.release();
        }
    }

    private static CartographyDefinition map() {
        var pages = IntStream.range(0, 100).mapToObj(index -> new MapPage("p" + index, "Page " + index, 64, 64,
            new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(), List.of(), List.of())).toList();
        return new CartographyDefinition("p85", true, CartographyDefinition.PageFallback.LAST_OPENED, pages);
    }
}
