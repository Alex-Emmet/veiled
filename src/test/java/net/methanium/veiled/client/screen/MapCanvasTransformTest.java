package net.methanium.veiled.client.screen;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import static org.junit.jupiter.api.Assertions.*;
import net.methanium.veiled.map.cartography.model.MapPoint;
import org.junit.jupiter.api.Test;

class MapCanvasTransformTest {
    @Test void inversesFitPanAndCursorAnchoredZoom() {
        var transform = MapCanvasTransform.fit(512, 256, 26, 54, 800, 400).pan(-30, 74);
        var point = new MapPoint(100, 80); var screen = transform.toScreen(point);
        assertEquals(point.x(), transform.toCanvas(screen.x(), screen.y()).x(), 1e-10);
        assertEquals(point.y(), transform.toCanvas(screen.x(), screen.y()).y(), 1e-10);
        var before = transform.toCanvas(240, 160);
        var zoomed = transform.zoom(240, 160, 1.5);
        assertEquals(before.x(), zoomed.toCanvas(240, 160).x(), 1e-10);
        assertEquals(before.y(), zoomed.toCanvas(240, 160).y(), 1e-10);
        var centered = zoomed.center(point, 300, 200).toScreen(point);
        assertEquals(300, centered.x(), 1e-10); assertEquals(200, centered.y(), 1e-10);
    }
    @Test void invalidScalesCannotCreateNoninvertibleTransforms() {
        assertThrows(IllegalArgumentException.class, () -> new MapCanvasTransform(0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new MapCanvasTransform(0, 0, Double.NaN, 0, 0));
    }
    @Test void largestPagesFitCompactViewportsWithoutCropping() {
        var transform = MapCanvasTransform.fit(8192, 8192, 26, 102, 268, 58);
        var min = transform.toScreen(new MapPoint(0, 0)); var max = transform.toScreen(new MapPoint(8192, 8192));
        assertTrue(min.x() >= 26 && min.y() >= 102);
        assertTrue(max.x() <= 294 && max.y() <= 160);
    }
}
