package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorJobs;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.cartography.ExactCartographyRaster;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.raster.PixelStroke;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.map.authoring.MapEditorAction;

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
    boolean eyedropper;
    private AtomicBoolean fillCancellation;
    private ExactCartographyRaster fillRaster;
    private static final String TASK_FILL = "fill";

    MapCanvasToolController(CartographyPaintSettings paint) { this.paint = paint; }

    void selectTool(Tool next) { cancel(); tool = next; }
    boolean filling() { return fillCancellation != null; }
    void cancel(CartographyEditorJobs jobs) {
        cancelFill(jobs);
        cancel();
    }

    void cancelFill(CartographyEditorJobs jobs) {
        if (fillCancellation != null) {
            fillCancellation.set(true);
            fillCancellation = null;
            closeFillRaster();
            jobs.cancel(TASK_FILL);
        }
    }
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

    Tool shortcut(int key) {
        return switch (key) {
            case InputConstants.KEY_B, InputConstants.KEY_P -> Tool.DRAW; case InputConstants.KEY_E -> Tool.ERASER;
            case InputConstants.KEY_L -> Tool.LINE; case InputConstants.KEY_F -> Tool.FILL;
            case InputConstants.KEY_T -> Tool.TEXT; case InputConstants.KEY_S -> Tool.SELECT;
            default -> null;
        };
    }

    boolean acceptsButton(int button) {
        boolean painting = tool == Tool.DRAW || tool == Tool.ERASER || tool == Tool.LINE
            || tool == Tool.RECTANGLE || tool == Tool.OUTLINE || tool == Tool.FILL;
        return button == InputConstants.MOUSE_BUTTON_LEFT
            || button == InputConstants.MOUSE_BUTTON_RIGHT && (painting || eyedropper);
    }

    void click(MapPage page, MapPage selectable, MapPoint point, double x, double y, double scale, boolean doubleClick, int button,
               boolean labelsEnabled, boolean linksEnabled, boolean paintEnabled, CartographyEditorJobs jobs,
               Function<MapEditorAction, Boolean> commit, Consumer<String> error, Runnable rebuild,
               Consumer<Runnable> checked, Consumer<MapPoint> label, Consumer<MapHotspot> selectedLink, Runnable selectedLabel, Runnable selectedDrawing) {
        if (eyedropper) {
            paint.selectButton(button);
            var slot = paint.active();
            ClientMapEditorState.sampleCartography(page.id(), (int) point.x(), (int) point.y(), sampled -> {
                if (sampled != 0) paint.setColor(slot, sampled);
                rebuild.run();
            });
            eyedropper = false;
            rebuild.run();
            return;
        }
        boolean labelTool = tool == Tool.TEXT, linkTool = tool == Tool.HOTSPOT || tool == Tool.POLYGON;
        if (labelTool && !labelsEnabled || linkTool && !linksEnabled
                || tool != Tool.SELECT && !labelTool && !linkTool && !paintEnabled) return;
        if (tool == Tool.TEXT) { selection.id(null); label.accept(point); return; }
        if (tool == Tool.FILL) { paint.selectButton(button); fillAt(page, point, jobs, commit, error); return; }
        checked.accept(() -> begin(selectable, point, new MapPoint(x, y), scale, doubleClick, button));
        if (tool == Tool.SELECT) {
            var hotspot = selection.hotspot(page);
            if (hotspot != null) selectedLink.accept(hotspot);
            else if (selection.element(page) != null) selectedLabel.run();
            else selectedDrawing.run();
        } else if (tool == Tool.POLYGON) rebuild.run();
    }

    void fillAt(MapPage snapshot, MapPoint point, CartographyEditorJobs jobs, Function<MapEditorAction, Boolean> commit, Consumer<String> error) {
        cancelFill(jobs);
        var cancelled = new AtomicBoolean();
        fillCancellation = cancelled;
        var context = CartographyGeometryPreviewController.captureContext(snapshot.id());
        boolean terrain = tool != Tool.ERASER && paint.source() == CartographyPaintSource.SURFACE;
        int color = tool == Tool.ERASER ? 0 : paint.color();
        ClientMapEditorState.readExactCartographyRaster(snapshot.id(),
            () -> !cancelled.get() && CartographyGeometryPreviewController.stillCurrent(context), (raster, failure) -> {
                if (fillCancellation != cancelled) {
                    if (raster != null) raster.close();
                    return;
                }
                if (failure != null) {
                    fillCancellation = null;
                    if (!(failure instanceof java.util.concurrent.CancellationException))
                        error.accept(Component.translatable("screen.veiled.cartography.load_failed").getString());
                    return;
                }
                fillRaster = raster;
                fill(snapshot, raster, point, jobs, commit, error, cancelled, context, terrain, color);
            });
    }

    private void fill(MapPage snapshot, ExactCartographyRaster raster, MapPoint point, CartographyEditorJobs jobs,
            Function<MapEditorAction, Boolean> commit, Consumer<String> error, AtomicBoolean cancelled,
            CartographyGeometryPreviewController.EditorWorkContext context, boolean terrain, int color) {
        jobs.submit(TASK_FILL, () -> raster.read(pixels -> terrain
            ? PixelPainting.fillSelection(pixels, snapshot.width(), snapshot.height(), (int) point.x(), (int) point.y(), 32_000_000,
                () -> cancelled.get() || Thread.currentThread().isInterrupted())
            : PixelPainting.fill(pixels, snapshot.width(), snapshot.height(), (int) point.x(), (int) point.y(), color, 32_000_000,
                () -> cancelled.get() || Thread.currentThread().isInterrupted())), (spans, failure) -> {
                if (fillCancellation != cancelled) return;
                fillCancellation = null;
                closeFillRaster();
                if (cancelled.get() || !CartographyGeometryPreviewController.stillCurrent(context)) return;
                if (failure != null) { error.accept(Component.translatable("screen.veiled.cartography.fill_too_large").getString()); return; }
                if (!spans.isEmpty()) {
                    try {
                        if (terrain) commit.apply(new MapEditorAction.PaintMapTerrain(snapshot.id(), spans));
                        else commit.apply(new MapEditorAction.PaintMapPixels(snapshot.id(), spans));
                    } catch (IllegalArgumentException invalid) {
                        error.accept(Component.translatable("screen.veiled.cartography.fill_too_large").getString());
                    }
                }
            });
    }

    private void closeFillRaster() {
        if (fillRaster == null) return;
        fillRaster.close();
        fillRaster = null;
    }

    boolean dragInput(MapPage page, MapCanvasTransform transform, double x, double y, Consumer<String> error) {
        try { return drag(page, point(page, transform, x, y), transform.scale()); }
        catch (IllegalArgumentException failure) { cancel(); error.accept(failure.getMessage()); return false; }
    }

    boolean releaseInput(MapPage page, MapCanvasTransform transform, UiRect canvas, int button, double x, double y,
                         Function<MapEditorAction, Boolean> commit, Runnable finishPolygon, Consumer<String> error) {
        if (!releasesGesture(button)) return false;
        try {
            if (canvas.contains(x, y)) drag(page, point(page, transform, x, y), transform.scale());
            var action = release(page, new MapPoint(x, y), transform.scale());
            if (action != null) { commit.apply(action); return true; }
            if (tool == Tool.HOTSPOT && !polygon.isEmpty()) { finishPolygon.run(); return true; }
        } catch (IllegalArgumentException failure) { cancel(); error.accept(failure.getMessage()); return true; }
        return false;
    }

    static MapPoint point(MapPage page, MapCanvasTransform transform, double x, double y) {
        var point = transform.toCanvas(x, y);
        return new MapPoint(Math.clamp(Math.floor(point.x()), 0, page.width() - 1), Math.clamp(Math.floor(point.y()), 0, page.height() - 1));
    }

    void deleteSelection(MapPage page, Function<MapEditorAction, Boolean> commit, Runnable cleared) {
        if (page == null || selection.element(page) == null && selection.hotspot(page) == null) return;
        MapEditorAction action = selection.element(page) != null ? new MapEditorAction.RemoveMapElement(page.id(), selection.id())
            : new MapEditorAction.RemoveMapHotspot(page.id(), selection.id());
        if (commit.apply(action)) { selection.id(null); cleared.run(); }
    }

    void finishPolygon(MapPage page, Consumer<MapHotspot> open, Consumer<String> error) {
        if (page == null || !finishPolygon()) { error.accept(Component.translatable("validation.veiled.cartography.polygon").getString()); return; }
        open.accept(new MapHotspot(UUID.randomUUID().toString(), page.displayName(), List.copyOf(polygon), 0,
            new MapHotspotAction.OpenPage(page.id(), MapPolygons.interiorPoint(polygon))));
        polygon.clear();
    }

    private MapEditorAction paintAction(MapPage page, List<PixelSpan> spans) {
        if (tool == Tool.ERASER || paint.source() != CartographyPaintSource.SURFACE)
            return new MapEditorAction.PaintMapPixels(page.id(), spans);
        var coverage = spans.stream().map(span -> new PixelSpan(span.x(), span.y(), span.length(), 0xFFFFFFFF)).toList();
        return new MapEditorAction.PaintMapTerrain(page.id(), coverage);
    }
}
