package net.methanium.veiled.map.cartography;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.map.*;
import org.junit.jupiter.api.Test;

class CartographyAuthoringTest {
    @Test void twoAnchorsRecoverRotationAndUniformScaleAtNegativeCoordinates() {
        var projection = MapProjection.calibrate(List.of(new WorldXZ(-100, -200), new WorldXZ(-90, -200)),
            List.of(new MapPoint(10, 20), new MapPoint(10, 40)));
        assertEquals(new MapPoint(0, 20), projection.project(-100, -195));
        var world = projection.unproject(new MapPoint(0, 20));
        assertEquals(-100, world.x(), 1e-9); assertEquals(-195, world.z(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> MapProjection.calibrate(List.of(new WorldXZ(0, 0), new WorldXZ(0, 0)), List.of(new MapPoint(0, 0), new MapPoint(1, 1))));
    }
    @Test void clippedBrushInterpolatesAndDoesNotPaintAnOffPageBorder() {
        var stroke = new PixelStroke(32, 32, 3, 0xFF112233);
        stroke.segment(new MapPoint(-1000, -10), new MapPoint(1000, -10));
        assertEquals(0, stroke.size());
        stroke.segment(new MapPoint(-1000, 10), new MapPoint(1000, 10));
        assertEquals(96, stroke.size());
        stroke.segment(new MapPoint(-1000, 10), new MapPoint(1000, 10));
        assertEquals(96, stroke.size());
        var pixels = PixelLayer.empty().paint(stroke.spans(CartographyLimits.PIXEL_SPANS), 32, 32);
        for (int x = 0; x < 32; x++) for (int y = 9; y <= 11; y++) assertEquals(0xFF112233, pixels.sample(x, y));
        assertEquals(2, stroke.spans(2).size());
    }
    @Test void resizeScalesCalibrationLabelsAndIncomingArrivalPointsTogether() {
        var original = new MapPage("base", "Base", 16, 16, new MapProjection(-8, -8, 0, 0, 1, 1),
            new MapDrawing(PixelLayer.empty().paint(List.of(new PixelSpan(2, 3, 2, 0xFF112233)), 16, 16),
                List.of(new MapElement.Label("label", new MapPoint(4, 4), "Room", 0xFF112233))), List.of(), List.of());
        var link = new MapHotspot("link", "Link", List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(4, 4)), 0,
            new MapHotspotAction.OpenPage("base", new MapPoint(8, 8)));
        var other = new MapPage("other", "Other", 16, 16, original.projection(), MapDrawing.empty(), List.of(link), List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(original, other));
        var resized = CartographyEdits.resize(book, new MapEditorAction.SetPageDimensions("base", 32, 32, MapEditorAction.SetPageDimensions.Mode.RESAMPLE));
        assertEquals(new MapPoint(16, 16), resized.page("base").projection().project(0, 0));
        assertEquals(0xFF112233, resized.page("base").drawing().pixels().sample(4, 6));
        assertEquals(new MapPoint(8, 8), ((MapElement.Label) resized.page("base").drawing().elements().getFirst()).position());
        assertEquals(new MapPoint(16, 16), ((MapHotspotAction.OpenPage) resized.page("other").hotspots().getFirst().action()).focus());
        var crop = CartographyEdits.resize(book, new MapEditorAction.SetPageDimensions("base", 3, 3, MapEditorAction.SetPageDimensions.Mode.CROP));
        assertEquals(original.projection(), crop.page("base").projection());
        assertTrue(crop.page("base").drawing().pixels().tiles().isEmpty());
        assertTrue(crop.page("base").drawing().elements().isEmpty());
    }
    @Test void polygonRegionsUseTheirFootprintAndVerticalBounds() {
        var outline = List.of(new MapPoint(-16, -16), new MapPoint(16, -16), new MapPoint(16, 0), new MapPoint(0, 0), new MapPoint(0, 16), new MapPoint(-16, 16));
        var region = new MapWorldRegion("room", "Room", -16, 0, -16, 16, 10, 16, 0, outline);
        assertTrue(CartographyValidator.validRegion(region));
        assertTrue(region.contains(-4, 4, 4)); assertFalse(region.contains(4, 4, 4)); assertFalse(region.contains(-4, 10, 4));
        var shape = new PolygonArea(outline);
        assertTrue(shape.intersectsChunk(-1, 0)); assertFalse(shape.intersectsChunk(1, 1));
        assertFalse(shape.contains(new PositionRegion(-1, 4, 4, 0, 0, 2)));
        for (PlayArea area : List.of(shape, new RectangleArea(-16, -32, 16, 32), new CircularPlayArea(-5, 6, 10))) {
            var gson = MapJson.create();
            assertEquals(area, gson.fromJson(gson.toJson(area, PlayArea.class), PlayArea.class));
        }
        assertEquals(new CircularPlayArea(-5, 6, 10), MapJson.create().fromJson("{\"centerX\":-5,\"centerZ\":6,\"radius\":10}", PlayArea.class));
    }
}
