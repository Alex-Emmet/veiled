package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.*;
import org.junit.jupiter.api.Test;

class MapCanvasToolControllerTest {
    @Test void orthogonalClosureCannotExceedTheVertexLimit() {
        var tools = new MapCanvasToolController();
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
        var tools = new MapCanvasToolController(); var page = page();
        assertNull(tools.begin(page, new MapPoint(0.9, 0.9), new MapPoint(0, 0), 8, false));
        assertTrue(tools.drag(page, new MapPoint(63.99, 63.99), 8));
        assertEquals(0, tools.pixels().getFirst().x());
        var action = assertInstanceOf(MapEditorAction.PaintMapPixels.class, tools.release(page, new MapPoint(63, 63), 8));
        var pixels = page.drawing().pixels().paint(action.spans(), 64, 64);
        for (var tile : pixels.tiles()) {
            int[] cells = tile.decode();
            for (int i = 0; i < cells.length; i++) if (i % 32 == i / 32) assertEquals(tools.color, cells[i]); else assertEquals(0, cells[i]);
        }
        assertNull(tools.release(page, new MapPoint(63, 63), 8)); assertTrue(tools.pixels().isEmpty());
    }
    @Test void clicksPaintOneCellAndExactOuterBoundaryClampsToLastCell() {
        var tools = new MapCanvasToolController(); var page = page();
        tools.begin(page, new MapPoint(64, 64), new MapPoint(0, 0), 1, false);
        var action = assertInstanceOf(MapEditorAction.PaintMapPixels.class, tools.release(page, new MapPoint(0, 0), 1));
        assertEquals(List.of(new PixelSpan(63, 63, 1, tools.color)), action.spans());
        tools.selectTool(MapCanvasToolController.Tool.ERASER);
        tools.begin(page, new MapPoint(32, 32), new MapPoint(0, 0), 1, false);
        assertEquals(0, assertInstanceOf(MapEditorAction.PaintMapPixels.class, tools.release(page, new MapPoint(0, 0), 1)).spans().getFirst().color());
    }
    @Test void cancelDropsPreviewAndHotspotsAreCellAlignedRectangles() {
        var tools = new MapCanvasToolController(); var page = page();
        tools.begin(page, new MapPoint(1, 1), new MapPoint(0, 0), 1, false); tools.cancel();
        assertNull(tools.release(page, new MapPoint(0, 0), 1));
        tools.selectTool(MapCanvasToolController.Tool.HOTSPOT);
        tools.begin(page, new MapPoint(1.9, 1.9), new MapPoint(0, 0), 1, false);
        tools.drag(page, new MapPoint(3.9, 4.9), 1); tools.release(page, new MapPoint(0, 0), 1);
        assertEquals(List.of(new MapPoint(1, 1), new MapPoint(4, 1), new MapPoint(4, 5), new MapPoint(1, 5)), tools.polygon);
    }
    @Test void overlappingHotspotsCycleByPriorityThenId() {
        var polygon = List.of(new MapPoint(0, 0), new MapPoint(8, 0), new MapPoint(8, 8), new MapPoint(0, 8));
        var first = new MapHotspot("first", "First", polygon, 2, new MapHotspotAction.OpenPage("base", new MapPoint(0, 0)));
        var second = new MapHotspot("second", "Second", polygon, 1, first.action());
        var page = CartographyEdits.hotspots(page(), List.of(second, first)); var selection = new MapCanvasSelection();
        selection.select(page, new MapPoint(2, 2), 1, false); assertEquals("first", selection.id);
        selection.select(page, new MapPoint(2, 2), 1, true); assertEquals("second", selection.id);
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
}
