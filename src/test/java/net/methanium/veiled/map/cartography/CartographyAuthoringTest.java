package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapJson;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.map.cartography.raster.ColoredPixelStroke;
import net.methanium.veiled.map.cartography.raster.PixelStroke;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class CartographyAuthoringTest {
    @Test void editingOneWorldRegionPreservesOtherRegionsAndTheirOrder() {
        var first = new MapWorldRegion("first", 0, 0, 0, 10, 20, 10, 1);
        var second = new MapWorldRegion("second", 20, 0, 20, 30, 20, 30, 2);
        var third = new MapWorldRegion("third", 30, 0, 30, 40, 20, 40, 3);
        var updated = new MapWorldRegion("first", 0, 0, 0, 15, 20, 15, 4);
        var original = CartographyEdits.regions(CartographyFixtures.page("base"), List.of(first, second));

        var expanded = CartographyEdits.putRegion(CartographyEdits.putRegion(original, updated), third);
        assertEquals(List.of(updated, second, third), expanded.worldRegions());
        assertEquals(List.of(updated, third), CartographyEdits.removeRegion(expanded, second.id()).worldRegions());
        assertEquals(List.of(first, second), original.worldRegions());
    }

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
        assertEquals(reordered, net.methanium.veiled.network.codec.cartography.CartographyCodec.decode(net.methanium.veiled.network.codec.cartography.CartographyCodec.encode(reordered)));
        var delta = CartographyDelta.between(book, reordered);
        assertEquals(reordered, net.methanium.veiled.network.codec.cartography.CartographyDeltaCodec.decode(net.methanium.veiled.network.codec.cartography.CartographyDeltaCodec.encode(delta)).apply(book));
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
    @Test void coloredBrushKeepsFirstSampleForOverlappingCellsAndMergesMatchingRuns() {
        var stroke = new ColoredPixelStroke(16, 8, 1);
        stroke.segment(new MapPoint(-4, 2), new MapPoint(12, 2), (x, y, t) -> x < 4 ? 0xFF112233 : 0xFF445566);
        stroke.segment(new MapPoint(0, 2), new MapPoint(12, 2), (x, y, t) -> 0xFFFFFFFF);
        assertEquals(List.of(new PixelSpan(0, 2, 4, 0xFF112233), new PixelSpan(4, 2, 9, 0xFF445566)), stroke.spans(CartographyLimits.PIXEL_SPANS));
    }
    @Test void brushTraversalHandlesReversedAndBoundarySegments() {
        var forward = new PixelStroke(8, 8, 1, 0xFFFFFFFF);
        var reverse = new PixelStroke(8, 8, 1, 0xFFFFFFFF);
        forward.segment(new MapPoint(-2, 3), new MapPoint(10, 3));
        reverse.segment(new MapPoint(10, 3), new MapPoint(-2, 3));
        assertEquals(forward.spans(100), reverse.spans(100));
        for (var point : List.of(new MapPoint(0, 0), new MapPoint(7, 0),
                new MapPoint(0, 7), new MapPoint(7, 7))) {
            forward.segment(point, point);
            forward.segment(point, point);
        }
        assertEquals(12, forward.size());
    }
    @Test void coloredBrushSamplesNewCellsInTraversalOrder() {
        var stroke = new ColoredPixelStroke(8, 8, 1);
        var samples = new java.util.ArrayList<Integer>();
        stroke.segment(new MapPoint(3, 2), new MapPoint(0, 2), (x, y, t) -> {
            samples.add(x);
            return 0xFF000000 | x;
        });
        stroke.segment(new MapPoint(0, 2), new MapPoint(4, 2), (x, y, t) -> {
            samples.add(x);
            return 0xFF000000 | x;
        });
        assertEquals(List.of(3, 2, 1, 0, 4), samples);
    }
    @Tag("large-fixture")
    @Test void brushesRejectCellsBeyondTheirPixelBudget() {
        var plain = new PixelStroke(513, 512, 1, 0xFFFFFFFF);
        var colored = new ColoredPixelStroke(513, 512, 1);
        for (int y = 0; y < 512; y++) {
            var start = new MapPoint(0, y);
            var end = new MapPoint(511, y);
            plain.segment(start, end);
            colored.segment(start, end, (x, row, t) -> 0xFFFFFFFF);
        }
        assertEquals(CartographyLimits.PIXEL_SPANS, plain.size());
        assertEquals(CartographyLimits.PIXEL_SPANS, colored.size());
        var extra = new MapPoint(512, 0);
        assertThrows(IllegalArgumentException.class, () -> plain.segment(extra, extra));
        assertThrows(IllegalArgumentException.class, () -> colored.segment(extra, extra, (x, y, t) -> 0xFFFFFFFF));
    }
    @Test void terrainPaintActionsRejectMasksAboveThePerActionCellBudget() {
        assertDoesNotThrow(() -> new MapEditorAction.PaintMapTerrain("base",
            List.of(new PixelSpan(0, 0, CartographyLimits.TERRAIN_CELLS_PER_ACTION, 0xFFFFFFFF))));
        assertThrows(IllegalArgumentException.class, () -> new MapEditorAction.PaintMapTerrain("base",
            List.of(new PixelSpan(0, 0, CartographyLimits.TERRAIN_CELLS_PER_ACTION + 1, 0xFFFFFFFF))));
        assertThrows(IllegalArgumentException.class, () -> new MapEditorAction.PaintMapTerrain("base",
            List.of(new PixelSpan(0, 0, 1, 0xFF112233))));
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
    @Test void pageWindowMovesPixelsProjectionLabelsAndIncomingLinksTogether() {
        var projection = new MapProjection(100, 200, 16, 16, 1, 1);
        var pixels = PixelLayer.empty().paint(List.of(new PixelSpan(4, 5, 1, 0xFF112233)), 32, 32);
        var page = new MapPage("base", "Base", 32, 32, projection,
            new MapDrawing(pixels, List.of(new MapElement.Label("label", new MapPoint(4, 5), "Label", 0xFFFFFFFF))), List.of(), List.of());
        var link = new MapHotspot("link", "Link", List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(4, 4)), 0,
            new MapHotspotAction.OpenPage("base", new MapPoint(8, 8)));
        var other = new MapPage("other", "Other", 32, 32, projection, MapDrawing.empty(), List.of(link), List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page, other));
        var window = new MapPageWindow(-8, -4, 32, 32);
        var result = CartographyEdits.editWindow(book, new MapEditorAction.EditPageWindow("base", window, false));
        var changed = result.page("base");
        assertEquals(40, changed.width()); assertEquals(36, changed.height());
        assertEquals(0xFF112233, changed.drawing().pixels().sample(12, 9));
        assertEquals(new MapPoint(12, 9), ((MapElement.Label) changed.drawing().elements().getFirst()).position());
        assertEquals(projection.project(105, 205).x() + 8, changed.projection().project(105, 205).x(), 1e-9);
        assertEquals(projection.project(105, 205).y() + 4, changed.projection().project(105, 205).y(), 1e-9);
        assertEquals(new MapPoint(16, 12), ((MapHotspotAction.OpenPage) result.page("other").hotspots().getFirst().action()).focus());
        assertEquals(result, CartographyDelta.between(book, result).apply(book));
    }

    @Test void pageWindowRejectsClippedObjectsUnlessDiscardWasConfirmed() {
        var label = new MapElement.Label("label", new MapPoint(1, 1), "Label", 0xFFFFFFFF);
        var page = new MapPage("base", "Base", 16, 16, new MapProjection(0, 0, 8, 8, 1, 1),
            new MapDrawing(PixelLayer.empty(), List.of(label)), List.of(), List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        var action = new MapEditorAction.EditPageWindow("base", new MapPageWindow(2, 2, 16, 16), false);
        assertThrows(RuntimeException.class, () -> CartographyEdits.editWindow(book, action));
        var discarded = CartographyEdits.editWindow(book, new MapEditorAction.EditPageWindow("base", action.window(), true));
        assertTrue(discarded.page("base").drawing().elements().isEmpty());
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
