package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.cartography.support.CartographyWorkspaceLayout;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.map.authoring.MapEditorAction;
import org.junit.jupiter.api.Test;

class MapCanvasToolControllerTest {
    @Test void orthogonalClosureCannotExceedTheVertexLimit() {
        var tools = new MapCanvasToolController(new CartographyPaintSettings());
        for (int i = 0; i < CartographyLimits.POLYGON_VERTICES; i++) tools.polygon.add(new MapPoint((i + 1) / 2, i / 2));
        assertFalse(tools.finishPolygon());
        assertEquals(CartographyLimits.POLYGON_VERTICES, tools.polygon.size());
        tools.polygon.removeLast();
        tools.polygon.add(new MapPoint(0, tools.polygon.getLast().y()));
        assertTrue(tools.finishPolygon());
        assertTrue(MapPolygons.orthogonal(tools.polygon));
    }
    private MapPage page() { return new MapPage("base", "Base", 64, 64, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(), List.of(), List.of()); }
    @Test void rapidDragInterpolatesSteppedCellsAndCommitsOnlyOnRelease() {
        var tools = new MapCanvasToolController(new CartographyPaintSettings()); var page = page();
        assertNull(tools.begin(page, new MapPoint(0.9, 0.9), new MapPoint(0, 0), 8, false, InputConstants.MOUSE_BUTTON_LEFT));
        assertTrue(tools.drag(page, new MapPoint(63.99, 63.99), 8));
        assertEquals(0, tools.pixels().getFirst().x());
        var action = assertInstanceOf(MapEditorAction.PaintMapPixels.class, tools.release(page, new MapPoint(63, 63), 8));
        var pixels = page.drawing().pixels().paint(action.spans(), 64, 64);
        for (var tile : pixels.tiles()) {
            int[] cells = tile.decode();
            for (int i = 0; i < cells.length; i++) if (i % 32 == i / 32) assertEquals(tools.paint.primary(), cells[i]); else assertEquals(0, cells[i]);
        }
        assertNull(tools.release(page, new MapPoint(63, 63), 8)); assertTrue(tools.pixels().isEmpty());
    }
    @Test void clicksPaintOneCellAndExactOuterBoundaryClampsToLastCell() {
        var tools = new MapCanvasToolController(new CartographyPaintSettings()); var page = page();
        tools.begin(page, new MapPoint(64, 64), new MapPoint(0, 0), 1, false, InputConstants.MOUSE_BUTTON_LEFT);
        var action = assertInstanceOf(MapEditorAction.PaintMapPixels.class, tools.release(page, new MapPoint(0, 0), 1));
        assertEquals(List.of(new PixelSpan(63, 63, 1, tools.paint.primary())), action.spans());
        tools.selectTool(MapCanvasToolController.Tool.ERASER);
        tools.begin(page, new MapPoint(32, 32), new MapPoint(0, 0), 1, false, InputConstants.MOUSE_BUTTON_LEFT);
        assertEquals(0, assertInstanceOf(MapEditorAction.PaintMapPixels.class, tools.release(page, new MapPoint(0, 0), 1)).spans().getFirst().color());
    }
    @Test void rightButtonUsesSecondaryAndCapturesColorForTheGesture() {
        var paint = new CartographyPaintSettings(); var tools = new MapCanvasToolController(paint); var page = page();
        tools.begin(page, new MapPoint(2, 2), new MapPoint(0, 0), 1, false, InputConstants.MOUSE_BUTTON_RIGHT);
        paint.setColor(CartographyPaintSettings.Slot.SECONDARY, 0xFFFF0000);
        tools.drag(page, new MapPoint(3, 2), 1);
        var action = assertInstanceOf(MapEditorAction.PaintMapPixels.class, tools.release(page, new MapPoint(3, 2), 1));
        assertTrue(action.spans().stream().allMatch(span -> span.color() == 0xFF367FA0));
        assertFalse(tools.releasesGesture(InputConstants.MOUSE_BUTTON_RIGHT));
    }
    @Test void mouseButtonsSelectSlotsAndProduceTheirConfiguredColors() {
        var paint = new CartographyPaintSettings();
        paint.setColor(CartographyPaintSettings.Slot.PRIMARY, 0xFFFF0000);
        paint.setColor(CartographyPaintSettings.Slot.SECONDARY, 0xFF0000FF);
        paint.selectButton(InputConstants.MOUSE_BUTTON_LEFT);
        assertEquals(CartographyPaintSettings.Slot.PRIMARY, paint.active());
        assertEquals(0xFFFF0000, paint.color());
        paint.selectButton(InputConstants.MOUSE_BUTTON_RIGHT);
        assertEquals(CartographyPaintSettings.Slot.SECONDARY, paint.active());
        assertEquals(0xFF0000FF, paint.color());

        var tools = new MapCanvasToolController(paint);
        var page = page();
        tools.begin(page, new MapPoint(5, 5), new MapPoint(0, 0), 1, false, InputConstants.MOUSE_BUTTON_RIGHT);
        var action = assertInstanceOf(MapEditorAction.PaintMapPixels.class,
            tools.release(page, new MapPoint(5, 5), 1));
        assertTrue(action.spans().stream().allMatch(span -> span.color() == 0xFF0000FF));
    }
    @Test void cancelDropsPreviewAndHotspotsAreCellAlignedRectangles() {
        var tools = new MapCanvasToolController(new CartographyPaintSettings()); var page = page();
        tools.begin(page, new MapPoint(1, 1), new MapPoint(0, 0), 1, false, InputConstants.MOUSE_BUTTON_LEFT); tools.cancel();
        assertNull(tools.release(page, new MapPoint(0, 0), 1));
        tools.selectTool(MapCanvasToolController.Tool.HOTSPOT);
        tools.begin(page, new MapPoint(1.9, 1.9), new MapPoint(0, 0), 1, false, InputConstants.MOUSE_BUTTON_LEFT);
        tools.drag(page, new MapPoint(3.9, 4.9), 1); tools.release(page, new MapPoint(0, 0), 1);
        assertEquals(List.of(new MapPoint(1, 1), new MapPoint(4, 1), new MapPoint(4, 5), new MapPoint(1, 5)), tools.polygon);
    }
    @Test void overlappingHotspotsCycleByPriorityThenId() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(8, 0), new MapPoint(8, 8), new MapPoint(0, 8));
        var first = new MapHotspot("first", "First", polygon, 2, new MapHotspotAction.OpenPage("base", new MapPoint(0, 0)));
        var second = new MapHotspot("second", "Second", polygon, 1, first.action());
        var page = CartographyEdits.hotspots(page(), List.of(second, first)); var selection = new MapCanvasSelection(); selection.id(null);
        selection.select(page, new MapPoint(2, 2), 1, false); assertEquals("first", selection.id());
        selection.select(page, new MapPoint(2, 2), 1, true); assertEquals("second", selection.id());
    }
    @Test void everyLayoutHonorsPanelVisibility() {
        for (int width : new int[] {320, 480, 699, 700, 1280}) for (int height : new int[] {240, 360, 720}) {
            var layout = CartographyWorkspaceLayout.calculate(width, height, false, true);
            assertTrue(layout.canvas().width() >= 100); assertTrue(layout.canvas().height() > 0);
            assertTrue(layout.inspector().width() >= 150);
            assertNull(layout.pages());
            var hidden = CartographyWorkspaceLayout.calculate(width, height, false, false);
            assertNull(hidden.pages()); assertNull(hidden.inspector());
            var pages = CartographyWorkspaceLayout.calculate(width, height, true, true);
            assertNotNull(pages.pages());
            if (width >= 980) assertNotNull(pages.inspector()); else assertNull(pages.inspector());
            assertTrue(layout.canvas().bottom() < layout.footer().top());
        }
    }

    @Test void pageBoundsDragMovesTheWindowWithoutScalingItsContents() {
        var page = page();
        var transform = new MapCanvasTransform(10, 20, 2, 0, 0);
        var bounds = new CartographyPageBoundsController();
        assertTrue(bounds.begin(page, transform, 10, 20));
        var preview = bounds.drag(transform, 18, 28);
        assertEquals(new MapPageWindow(4, 4, 64, 64), preview);
        assertEquals(preview, bounds.finish());
        assertFalse(bounds.dragging());
    }
}
