package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.map.cartography.model.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapViewerNavigationTest {
    @Test void pageControlsStayInsideTheViewerWithoutChangingItsSize() {
        var pages = CartographyViewerLayout.compute(1280, 720, 512, 512, true);
        var map = CartographyViewerLayout.compute(1280, 720, 512, 512, false);
        assertTrue(pages.window().width() <= 1264); assertTrue(pages.window().height() <= 704);
        assertTrue(pages.window().contains(pages.viewport().left(), pages.viewport().top()));
        assertNull(map.pages()); assertTrue(map.window().contains(map.viewport().right() - 1, map.viewport().bottom() - 1));
        assertEquals(map.window(), pages.window());
    }
    @Test void linksToTheSamePageKeepDifferentArrivalPoints() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(4, 4), new MapPoint(0, 4));
        var a = new MapPage("a", "A", 64, 64, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(),
            List.of(new MapHotspot("west", "West door", polygon, 0, new MapHotspotAction.OpenPage("b", new MapPoint(4, 4))),
                new MapHotspot("east", "East door", polygon, 1, new MapHotspotAction.OpenPage("b", new MapPoint(40, 40)))), List.of());
        var b = new MapPage("b", "B", 64, 64, a.projection(), MapDrawing.empty(), List.of(), List.of());
        var book = new CartographyDefinition("a", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(a, b));
        var links = book.indexedPages().connections("a", 0, 10).rows();
        assertEquals(2, links.size()); assertNotEquals(links.get(0).focus(), links.get(1).focus());
    }
    @Test void overviewUsesExistingOutgoingAndIncomingHotspots() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 10), new MapPoint(0, 10));
        var a = new MapPage("a", "A", 64, 64, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(),
            List.of(new MapHotspot("link", "Up", polygon, 0, new MapHotspotAction.OpenPage("b", new MapPoint(20, 20)))), List.of());
        var b = new MapPage("b", "B", 64, 64, a.projection(), MapDrawing.empty(), List.of(), List.of());
        var book = new CartographyDefinition("a", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(a, b));
        var outgoing = book.indexedPages().connections("a", 0, 1).rows().getFirst();
        assertTrue(outgoing.outgoing()); assertEquals("b", outgoing.pageId()); assertEquals(new MapPoint(20, 20), outgoing.focus());
        var incoming = book.indexedPages().connections("b", 0, 1).rows().getFirst();
        assertFalse(incoming.outgoing()); assertEquals("a", incoming.pageId()); assertTrue(MapPolygons.contains(polygon, incoming.focus()));
    }

    @Test void connectionWindowsKeepBookOrderAndClampWhenScrolledPastTheEnd() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(4, 4), new MapPoint(0, 4));
        var focus = new MapPoint(1, 1);
        var projection = new MapProjection(0, 0, 0, 0, 1, 1);
        var a = new MapPage("a", "A", 64, 64, projection, MapDrawing.empty(),
            List.of(new MapHotspot("forward", "Forward", polygon, 0, new MapHotspotAction.OpenPage("b", focus))), List.of());
        var b = new MapPage("b", "B", 64, 64, projection, MapDrawing.empty(), List.of(
            new MapHotspot("back", "Back", polygon, 0, new MapHotspotAction.OpenPage("a", focus)),
            new MapHotspot("self", "Self", polygon, 1, new MapHotspotAction.OpenPage("b", focus)),
            new MapHotspot("dangling", "Dangling", polygon, 2, new MapHotspotAction.OpenPage("missing", focus))), List.of());
        var book = new CartographyDefinition("a", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(a, b));

        var first = book.indexedPages().connections("b", 0, 1);
        var last = book.indexedPages().connections("b", 99, 2);

        assertEquals(3, first.total());
        assertEquals("Forward", first.rows().getFirst().label());
        assertFalse(first.rows().getFirst().outgoing());
        assertEquals(1, last.offset());
        assertEquals(List.of("Back", "Self"), last.rows().stream().map(CartographyPages.Connection::label).toList());
    }
}
