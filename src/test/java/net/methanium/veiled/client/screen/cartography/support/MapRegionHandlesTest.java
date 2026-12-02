package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapRegionHandlesTest {
    @Test void cornerDragUsesInverseCalibrationAndKeepsOrthogonalEdges() {
        var points = List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 10), new MapPoint(0, 10));
        var projection = new MapProjection(0, 0, 0, 0, 1, 1, 0.2, -0.3);
        var transform = new MapCanvasTransform(30.3, 50.7, 4, 0, 0); var handles = new MapRegionHandles();
        var start = transform.toScreen(projection.project(0, 0)); var target = transform.toScreen(projection.project(2, 3));
        assertTrue(handles.begin(points, projection, transform, start.x(), start.y()));
        var moved = handles.drag(projection, transform, target.x(), target.y());
        assertEquals(new MapPoint(2, 3), moved.getFirst()); assertTrue(MapPolygons.orthogonal(moved)); assertTrue(MapPolygons.valid(moved));
        assertEquals(new MapPoint(10, 3), moved.get(1)); assertEquals(new MapPoint(2, 10), moved.getLast());
    }
    @Test void edgeContextCanAddAndRemoveCornersWithoutInvalidPolygons() {
        var points = List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 5), new MapPoint(5, 5), new MapPoint(5, 10), new MapPoint(0, 10));
        var projection = new MapProjection(0, 0, 0, 0, 1, 1); var transform = new MapCanvasTransform(0, 0, 8, 0, 0);
        var handles = new MapRegionHandles();
        assertTrue(handles.begin(points, projection, transform, 40, 0)); var split = handles.split();
        assertEquals(8, split.size()); assertTrue(MapPolygons.valid(split)); assertTrue(MapPolygons.orthogonal(split));
        assertTrue(handles.begin(points, projection, transform, 80, 40)); var removed = handles.remove();
        assertEquals(4, removed.size()); assertTrue(MapPolygons.valid(removed)); assertTrue(MapPolygons.orthogonal(removed));
    }
}
