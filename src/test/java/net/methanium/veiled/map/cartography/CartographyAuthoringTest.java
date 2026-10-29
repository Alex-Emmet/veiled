package net.methanium.veiled.map.cartography;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.map.*;
import org.junit.jupiter.api.Test;

class CartographyAuthoringTest {
    @Test void paintingSharesUntouchedTilesAndPatchesDeletedRows() {
        var before = PixelLayer.empty().paint(List.of(new PixelSpan(0, 0, 64, 0xFF112233), new PixelSpan(0, 32, 32, 0xFF445566)), 64, 64);
        var after = before.paint(List.of(new PixelSpan(0, 0, 1, 0xFF778899)), 64, 64);
        assertSame(before.tile(1, 0), after.tile(1, 0)); assertSame(before.tile(0, 1), after.tile(0, 1));
        assertEquals(0xFF112233, before.sample(0, 0)); assertEquals(0xFF778899, after.sample(0, 0));
        var delta = after.difference(before); assertEquals(1, delta.tiles().size()); assertEquals(after, before.patch(delta));
        var empty = before.paint(List.of(new PixelSpan(0, 0, 64, 0), new PixelSpan(0, 32, 32, 0)), 64, 64);
        assertEquals(PixelLayer.empty(), empty); assertEquals(empty, before.patch(empty.difference(before)));
    }
    @Test void pageDuplicationReorderingAndCodecsPreservePresentationSettings() {
        var style = new MapLabelStyle("Rooms", 2, 16, 7);
        var label = new MapElement.Label("label", new MapPoint(4, 4), "Room", 0xFF112233, style);
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(10, 0), new MapPoint(10, 10), new MapPoint(0, 10));
        var page = new MapPage("base", "Base", 32, 32, new MapProjection(0, 0, 0, 0, 1, 1), new MapDrawing(PixelLayer.empty(), List.of(label)),
            List.of(new MapHotspot("door", "Door", polygon, 0, new MapHotspotAction.OpenPage("base", new MapPoint(4, 4)))), List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page), java.util.Map.of("Ink", 0xFF112233));
        var duplicate = CartographyEdits.duplicatePage(book, "base", "copy", "Copy");
        assertEquals(style, ((MapElement.Label) duplicate.page("copy").drawing().elements().getFirst()).style());
        assertNotEquals(label.id(), duplicate.page("copy").drawing().elements().getFirst().id());
        assertEquals("copy", ((MapHotspotAction.OpenPage) duplicate.page("copy").hotspots().getFirst().action()).pageId());
        var reordered = CartographyEdits.movePage(duplicate, "copy", 0);
        assertEquals("copy", reordered.pages().getFirst().id()); assertEquals(book.palette(), reordered.palette());
        assertEquals(reordered, net.methanium.veiled.network.CartographyCodec.decode(net.methanium.veiled.network.CartographyCodec.encode(reordered)));
        var delta = CartographyDelta.between(book, reordered);
        assertEquals(reordered, net.methanium.veiled.network.CartographyDeltaCodec.decode(net.methanium.veiled.network.CartographyDeltaCodec.encode(delta)).apply(book));
        var gson = MapJson.create(); assertEquals(reordered, gson.fromJson(gson.toJson(reordered), CartographyDefinition.class));
        var oldJson = gson.toJsonTree(book).getAsJsonObject(); oldJson.remove("palette");
        oldJson.getAsJsonArray("pages").get(0).getAsJsonObject().getAsJsonObject("drawing").getAsJsonArray("elements").get(0).getAsJsonObject().remove("style");
        var migrated = gson.fromJson(oldJson, CartographyDefinition.class);
        assertTrue(migrated.palette().isEmpty()); assertEquals(MapLabelStyle.DEFAULT, ((MapElement.Label) migrated.page("base").drawing().elements().getFirst()).style());
    }
    @Test void issueTargetsRemainStableAfterPageReordering() {
        var page = new MapPage("base", "Base", 32, 32, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(), List.of(), List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        var duplicate = CartographyEdits.duplicatePage(book, "base", "copy", "Copy");
        var target = CartographyIssueTarget.resolve(duplicate, "cartography.pages[1].projection");
        assertEquals("copy", target.pageId()); assertEquals("projection", target.section());
        assertNotNull(CartographyEdits.movePage(duplicate, "copy", 0).page(target.pageId()));
    }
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
