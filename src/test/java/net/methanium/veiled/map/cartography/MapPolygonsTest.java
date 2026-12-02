package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.model.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapPolygonsTest {
    @Test void concaveFocusIsInsideEvenWhenCentroidIsOutside() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 2),
            new MapPoint(2, 2), new MapPoint(2, 10), new MapPoint(0, 10));
        assertTrue(MapPolygons.valid(polygon));
        assertFalse(MapPolygons.contains(polygon, MapPolygons.centroid(polygon)));
        assertTrue(MapPolygons.contains(polygon, MapPolygons.interiorPoint(polygon)));
        assertTrue(MapPolygons.contains(polygon.reversed(), MapPolygons.interiorPoint(polygon.reversed())));
    }
    @Test void generalPolygonsStillAllowDiagonalEdges() {
        var triangle = List.of(new MapPoint(0, 0), new MapPoint(8, 0), new MapPoint(4, 8));
        assertTrue(MapPolygons.valid(triangle));
        assertFalse(MapPolygons.orthogonal(triangle));
    }
}
