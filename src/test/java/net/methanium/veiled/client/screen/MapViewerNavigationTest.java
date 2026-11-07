package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.map.cartography.*;
import org.junit.jupiter.api.Test;

class MapViewerNavigationTest {
    @Test void compactAndExpandedLayoutsKeepTheirControlsInsideTheViewer() {
        var compact = CartographyViewerLayout.compute(1280, 720, false, true);
        var expanded = CartographyViewerLayout.compute(1280, 720, true, false);
        assertTrue(compact.window().width() <= 520); assertTrue(compact.window().height() <= 410);
        assertTrue(compact.window().contains(compact.viewport().left(), compact.viewport().top()));
        assertNull(expanded.pages()); assertTrue(expanded.window().contains(expanded.viewport().right() - 1, expanded.viewport().bottom() - 1));
        assertTrue(expanded.window().width() > compact.window().width());
    }
    @Test void linksToTheSamePageKeepDifferentArrivalPoints() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(4, 4), new MapPoint(0, 4));
        var a = new MapPage("a", "A", 64, 64, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(),
            List.of(new MapHotspot("west", "West door", polygon, 0, new MapHotspotAction.OpenPage("b", new MapPoint(4, 4))),
                new MapHotspot("east", "East door", polygon, 1, new MapHotspotAction.OpenPage("b", new MapPoint(40, 40)))), List.of());
        var b = new MapPage("b", "B", 64, 64, a.projection(), MapDrawing.empty(), List.of(), List.of());
        var book = new CartographyDefinition("a", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(a, b));
        var links = MapViewerScreen.connections(book, "a");
        assertEquals(2, links.size()); assertNotEquals(links.get(0).focus(), links.get(1).focus());
    }
    @Test void overviewUsesExistingOutgoingAndIncomingHotspots() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 10), new MapPoint(0, 10));
        var a = new MapPage("a", "A", 64, 64, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(),
            List.of(new MapHotspot("link", "Up", polygon, 0, new MapHotspotAction.OpenPage("b", new MapPoint(20, 20)))), List.of());
        var b = new MapPage("b", "B", 64, 64, a.projection(), MapDrawing.empty(), List.of(), List.of());
        var book = new CartographyDefinition("a", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(a, b));
        var outgoing = MapViewerScreen.connections(book, "a").getFirst();
        assertTrue(outgoing.outgoing()); assertEquals("b", outgoing.pageId()); assertEquals(new MapPoint(20, 20), outgoing.focus());
        var incoming = MapViewerScreen.connections(book, "b").getFirst();
        assertFalse(incoming.outgoing()); assertEquals("a", incoming.pageId()); assertTrue(MapPolygons.contains(polygon, incoming.focus()));
    }
}
