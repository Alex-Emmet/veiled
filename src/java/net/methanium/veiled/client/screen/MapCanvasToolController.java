package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.*;

/** A drag is local until release, when all painted cells become one editor action. */
final class MapCanvasToolController {
    enum Tool { SELECT, DRAW, ERASER, LINE, RECTANGLE, OUTLINE, FILL, TEXT, HOTSPOT, POLYGON, PAN }
    Tool tool = Tool.DRAW;
    final MapCanvasSelection selection = new MapCanvasSelection();
    final List<MapPoint> polygon = new ArrayList<>();
    private MapPoint dragStart, last;
    private final List<PixelSpan> spans = new ArrayList<>();
    MapElement preview;
    List<MapPoint> movedPolygon = List.of();
    final CartographyPaintSettings paint;
    private int gestureColor;
    private int gestureButton = -1;
    private PixelStroke stroke;

    MapCanvasToolController(CartographyPaintSettings paint) { this.paint = paint; }

    void selectTool(Tool next) { cancel(); tool = next; }
    void cancel() { preview = null; dragStart = null; last = null; stroke = null; gestureButton = -1; movedPolygon = List.of(); polygon.clear(); spans.clear(); }
    boolean releasesGesture(int button) { return gestureButton == button; }
    List<PixelSpan> pixels() { return stroke == null ? List.copyOf(spans) : stroke.spans(CartographyLimits.PIXEL_SPANS); }

    boolean finishPolygon() {
        if (polygon.size() < 3) return false;
        var closed = new ArrayList<>(polygon);
        var first = closed.getFirst(); var last = closed.getLast();
        if (last.x() != first.x() && last.y() != first.y()) {
            if (closed.size() >= CartographyLimits.POLYGON_VERTICES) return false;
            closed.add(new MapPoint(first.x(), last.y()));
        }
        if (!MapPolygons.valid(closed) || !MapPolygons.orthogonal(closed)) return false;
        polygon.clear(); polygon.addAll(closed);
        return true;
    }

    private MapPoint cell(MapPage page, MapPoint point) {
        return new MapPoint(Math.clamp((int) Math.floor(point.x()), 0, page.width() - 1), Math.clamp((int) Math.floor(point.y()), 0, page.height() - 1));
    }

    MapEditorAction begin(MapPage page, MapPoint point, MapPoint screen, double scale, boolean cycle, int mouseButton) {
        boolean painting = tool == Tool.DRAW || tool == Tool.ERASER || tool == Tool.LINE
            || tool == Tool.RECTANGLE || tool == Tool.OUTLINE;
        if (painting) paint.selectButton(mouseButton);
        gestureButton = mouseButton;
        gestureColor = tool == Tool.ERASER ? 0 : paint.color();
        point = cell(page, point);
        if (tool == Tool.POLYGON) {
            if (polygon.size() >= CartographyLimits.POLYGON_VERTICES) return null;
            if (!polygon.isEmpty()) {
                var previous = polygon.getLast();
                point = Math.abs(point.x() - previous.x()) > Math.abs(point.y() - previous.y())
                    ? new MapPoint(point.x(), previous.y()) : new MapPoint(previous.x(), point.y());
            }
            if (!polygon.contains(point)) polygon.add(point);
            return null;
        }
        dragStart = last = point;
        if (tool == Tool.SELECT) selection.select(page, point, 6 / scale, cycle, scale);
        else if (tool == Tool.DRAW || tool == Tool.ERASER) {
            stroke = new PixelStroke(page.width(), page.height(), paint.diameter(), gestureColor);
            stroke.segment(point, point);
        }
        else drag(page, point, scale);
        return null;
    }

    boolean drag(MapPage page, MapPoint end, double scale) {
        if (dragStart == null) return false;
        end = cell(page, end);
        if (tool == Tool.SELECT) {
            var selected = selection.element(page); var hotspot = selection.hotspot(page);
            if (selected != null) preview = CartographyEdits.move(selected, end.x() - dragStart.x(), end.y() - dragStart.y());
            else if (hotspot != null) {
                double dx = end.x() - dragStart.x(), dy = end.y() - dragStart.y();
                movedPolygon = hotspot.polygon().stream().map(p -> new MapPoint(p.x() + dx, p.y() + dy)).toList();
            }
        } else if (tool == Tool.HOTSPOT) {
            polygon.clear();
            double left = Math.min(dragStart.x(), end.x()), top = Math.min(dragStart.y(), end.y());
            double right = Math.max(dragStart.x(), end.x()) + 1, bottom = Math.max(dragStart.y(), end.y()) + 1;
            polygon.addAll(List.of(new MapPoint(left, top), new MapPoint(right, top), new MapPoint(right, bottom), new MapPoint(left, bottom)));
        } else if (tool == Tool.DRAW || tool == Tool.ERASER) {
            if (!last.equals(end)) {
                stroke.segment(last, end); last = end;
            }
        } else if (tool == Tool.LINE || tool == Tool.RECTANGLE || tool == Tool.OUTLINE) {
            if (tool == Tool.LINE) {
                stroke = new PixelStroke(page.width(), page.height(), paint.diameter(), gestureColor); stroke.segment(dragStart, end); return true;
            }
            spans.clear();
            spans.addAll(tool == Tool.LINE ? PixelPainting.line((int) dragStart.x(), (int) dragStart.y(), (int) end.x(), (int) end.y(), gestureColor)
                : PixelPainting.rectangle((int) dragStart.x(), (int) dragStart.y(), (int) end.x(), (int) end.y(), gestureColor, tool == Tool.RECTANGLE));
        }
        return true;
    }

    MapEditorAction release(MapPage page, MapPoint screen, double scale) {
        if (dragStart == null) return null;
        MapEditorAction action = null;
        var pixels = pixels();
        if (!pixels.isEmpty()) action = paintAction(page, pixels);
        else if (preview != null && CartographyValidator.validElement(page, preview) && !preview.equals(selection.element(page)))
            action = new MapEditorAction.ReplaceMapElement(page.id(), preview);
        else if (!movedPolygon.isEmpty()) {
            var hotspot = selection.hotspot(page);
            var replacement = new MapHotspot(hotspot.id(), hotspot.label(), movedPolygon, hotspot.priority(), hotspot.action());
            if (CartographyValidator.validHotspot(replacement) && movedPolygon.stream().allMatch(p -> CartographyValidator.inside(page, p)))
                action = new MapEditorAction.ReplaceMapHotspot(page.id(), replacement);
        }
        preview = null; dragStart = null; last = null; stroke = null; gestureButton = -1; movedPolygon = List.of(); spans.clear();
        return action;
    }

    private MapEditorAction paintAction(MapPage page, List<PixelSpan> spans) {
        if (tool == Tool.ERASER || paint.source() != CartographyPaintSource.SURFACE)
            return new MapEditorAction.PaintMapPixels(page.id(), spans);
        var coverage = spans.stream().map(span -> new PixelSpan(span.x(), span.y(), span.length(), 0xFFFFFFFF)).toList();
        return new MapEditorAction.PaintMapTerrain(page.id(), coverage);
    }
}
