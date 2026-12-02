package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.model.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class MapHotspotTest {
    @Test void convexConcaveReversedEdgesAndOutside() {
        var square = CartographyFixtures.polygon();
        assertTrue(MapPolygons.contains(square, new MapPoint(20, 20)));
        assertTrue(MapPolygons.contains(square.reversed(), new MapPoint(20, 20)));
        assertTrue(MapPolygons.contains(square, new MapPoint(10, 20)));
        assertTrue(MapPolygons.contains(square, new MapPoint(10, 10)));
        assertFalse(MapPolygons.contains(square, new MapPoint(-1, -1)));
        var concave = List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 10),
            new MapPoint(5, 5), new MapPoint(0, 10));
        assertTrue(MapPolygons.valid(concave));
        assertTrue(MapPolygons.contains(concave, new MapPoint(5, 2)));
        assertFalse(MapPolygons.contains(concave, new MapPoint(5, 9)));
    }
    @Test void rejectsSelfIntersectionRepeatedVerticesAndCollinearPolygons() {
        assertFalse(MapPolygons.valid(List.of(new MapPoint(0, 0), new MapPoint(10, 10), new MapPoint(10, 0), new MapPoint(0, 10))));
        assertFalse(MapPolygons.valid(List.of(new MapPoint(0, 0), new MapPoint(1, 1), new MapPoint(2, 2))));
        assertFalse(MapPolygons.valid(List.of(new MapPoint(0, 0), new MapPoint(1, 1), new MapPoint(0, 0))));
        assertFalse(MapPolygons.valid(List.of(new MapPoint(0, 0), new MapPoint(1, 1))));
    }
    @Test void sharedEdgesAndOverlapsUsePriorityThenIdRegardlessOfOrder() {
        var action = new MapHotspotAction.OpenPage("base", new MapPoint(20, 20));
        var a = new MapHotspot("a", "a", CartographyFixtures.polygon(), 1, action);
        var b = new MapHotspot("b", "b", CartographyFixtures.polygon(), 1, action);
        assertEquals(a, MapPolygons.hit(List.of(b, a), new MapPoint(10, 20)));
        b = new MapHotspot("b", "b", b.polygon(), 2, action);
        assertEquals(b, MapPolygons.hit(List.of(a, b), new MapPoint(20, 20)));
    }
}
