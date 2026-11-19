package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.TexturePreparationBudget;
import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

public final class MapCanvasRenderer {
    private MapCanvasRenderer() {}
    private static final MapTileRenderer raster = new MapTileRenderer();
    private static TexturePreparationBudget textureBudget = new TexturePreparationBudget(12);
    public static void beginFrame() { textureBudget = new TexturePreparationBudget(12); }
    public static void trimTextures() {
        raster.trim();
        if (System.nanoTime() - previewUsed > 2_000_000_000L) { previewSource = previewPixels = null; previewGesture = List.of(); }
    }
    public static void clearTextures() {
        raster.clear(); previewSource = previewPixels = null; previewGesture = List.of(); sortedLabels.clear();
    }
    public static void releaseDocument(CartographyDefinition document) {
        for (var page : document.pages()) { raster.release(page.drawing().pixels()); sortedLabels.remove(page.drawing()); }
    }
    private static PixelLayer previewSource, previewPixels;
    private static List<PixelSpan> previewGesture = List.of();
    private static long previewUsed;
    private static final Map<MapDrawing, List<MapElement>> sortedLabels = new IdentityHashMap<>();
    static float edge(double value) { return (float) value; }
    record RasterState(List<PixelSpan> spans, MapCanvasTransform transform, MapPoint top, MapPoint bottom,
            Matrix3x2fc pose, ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public void buildVertices(VertexConsumer vertices) {
            for (var span : spans) {
                if (span.y() + 1 <= top.y() || span.y() >= bottom.y() || span.x() + span.length() <= top.x() || span.x() >= bottom.x()) continue;
                var a = transform.toScreen(new MapPoint(span.x(), span.y())); var b = transform.toScreen(new MapPoint(span.x() + span.length(), span.y() + 1));
                float left = edge(a.x()), right = edge(b.x()), upper = edge(a.y()), lower = edge(b.y());
                if (left == right || upper == lower) continue;
                vertices.addVertexWith2DPose(pose, left, upper).setColor(span.color());
                vertices.addVertexWith2DPose(pose, left, lower).setColor(span.color());
                vertices.addVertexWith2DPose(pose, right, lower).setColor(span.color());
                vertices.addVertexWith2DPose(pose, right, upper).setColor(span.color());
            }
        }
    }
    private record GridState(MapPage page, MapCanvasTransform transform, MapPoint top, MapPoint bottom, int color,
            Matrix3x2fc pose, ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public void buildVertices(VertexConsumer vertices) {
            var min = transform.toScreen(new MapPoint(0, 0)); var max = transform.toScreen(new MapPoint(page.width(), page.height()));
            for (int x = Math.max(0, (int) Math.ceil(top.x())); x <= Math.min(page.width(), (int) Math.ceil(bottom.x())); x++) {
                float left = edge(transform.toScreen(new MapPoint(x, 0)).x());
                quad(vertices, left, edge(min.y()), left + 1, edge(max.y()));
            }
            for (int y = Math.max(0, (int) Math.ceil(top.y())); y <= Math.min(page.height(), (int) Math.ceil(bottom.y())); y++) {
                float upper = edge(transform.toScreen(new MapPoint(0, y)).y());
                quad(vertices, edge(min.x()), upper, edge(max.x()), upper + 1);
            }
        }
        private void quad(VertexConsumer vertices, float left, float top, float right, float bottom) {
            vertices.addVertexWith2DPose(pose, left, top).setColor(color);
            vertices.addVertexWith2DPose(pose, left, bottom).setColor(color);
            vertices.addVertexWith2DPose(pose, right, bottom).setColor(color);
            vertices.addVertexWith2DPose(pose, right, top).setColor(color);
        }
    }

    public static void render(GuiGraphicsExtractor graphics, MapPage page, MapCanvasTransform transform, MapRenderOptions options, UiRect viewport) {
        render(graphics, page, transform, options, viewport, null);
    }

    public static void render(GuiGraphicsExtractor graphics, MapPage page, MapCanvasTransform transform, MapRenderOptions options,
            UiRect viewport, List<UiRect> paintMask) {
        MapPoint min = transform.toScreen(new MapPoint(0, 0)), max = transform.toScreen(new MapPoint(page.width(), page.height()));
        if (min.x() >= viewport.right() || min.y() >= viewport.bottom() || max.x() <= viewport.left() || max.y() <= viewport.top()) return;
        graphics.enableScissor(Math.max(viewport.left(), (int) Math.floor(min.x())), Math.max(viewport.top(), (int) Math.floor(min.y())),
            Math.min(viewport.right(), (int) Math.ceil(max.x())), Math.min(viewport.bottom(), (int) Math.ceil(max.y())));
        try {
            var top = transform.toCanvas(viewport.left(), viewport.top()); var bottom = transform.toCanvas(viewport.right(), viewport.bottom());
            var pixels = page.drawing().pixels();
            if (!options.gesture().isEmpty()) {
                previewUsed = System.nanoTime();
                if (previewSource != pixels || !previewGesture.equals(options.gesture())) {
                    previewSource = pixels; previewGesture = options.gesture();
                    previewPixels = pixels.paint(previewGesture, page.width(), page.height());
                }
                pixels = previewPixels;
            }
            graphics.nextStratum();
            raster.render(graphics, pixels, transform, top, bottom, textureBudget, paintMask);
            graphics.nextStratum();
            var scissor = graphics.scissorStack.peek();
            if (scissor != null && options.showGrid() && options.gridOpacity() > 0 && transform.scale() >= 4)
                graphics.guiRenderState.addGuiElement(new GridState(page, transform, top, bottom, options.gridOpacity() << 24 | 0x493426,
                    new Matrix3x2f(graphics.pose()), scissor, scissor));
            graphics.nextStratum();
            boolean previewPresent = false;
            var occupied = new ArrayList<UiRect>();
            var labels = sortedLabels(page.drawing());
            for (var element : labels) {
                var rendered = options.preview() != null && options.preview().id().equals(element.id()) ? options.preview() : element;
                previewPresent |= rendered == options.preview();
                label(graphics, transform, rendered, top, bottom, options.declutterLabels() && transform.scale() < 1 ? occupied : null);
                if (element.id().equals(options.selectedId())) outline(graphics, transform, CartographyValidator.points(rendered), 0xFF367FA0, false);
            }
            if (options.preview() != null && !previewPresent) label(graphics, transform, options.preview(), top, bottom, null);
            graphics.nextStratum();
            for (var hotspot : page.hotspots()) if (options.showHotspots() || hotspot.id().equals(options.selectedId()))
                outline(graphics, transform, hotspot.polygon(), hotspot.id().equals(options.selectedId()) ? 0xFFE46820 : 0xAA367FA0, true);
            if (options.showHotspots()) {
                outline(graphics, transform, options.polygon(), 0xFFE46820, false);
            }
            var player = options.player();
            var playerMarker = options.marker();
            if (playerMarker != null || player != null) {
                graphics.nextStratum();
                // Markers keep a fixed screen size, even when the page is smaller than the arrow.
                graphics.disableScissor();
                graphics.enableScissor(viewport.left(), viewport.top(), viewport.right(), viewport.bottom());
                var marker = playerMarker == null
                    ? MapPlayerMarker.of(page, player.getX(), player.getY(), player.getZ(), player.getYRot()) : playerMarker;
                var position = markerPosition(page, transform, marker);
                int color = switch (marker.presence()) { case OUTSIDE -> 0xFFB35424; case INSIDE -> 0xFF2F6983; case UNCONFIGURED -> 0xFF777777; };
                double angle = marker.heading(), dx = Math.cos(angle), dy = Math.sin(angle);
                var tip = new MapPoint(position.x() + dx * 7, position.y() + dy * 7);
                var left = new MapPoint(position.x() - dx * 4 - dy * 4, position.y() - dy * 4 + dx * 4);
                var right = new MapPoint(position.x() - dx * 4 + dy * 4, position.y() - dy * 4 - dx * 4);
                if (playerMarker != null) {
                    invertMarker(graphics, position, left, tip, right, marker.presence());
                } else {
                    if (marker.presence() != MapPlayerMarker.Presence.UNCONFIGURED) {
                        line(graphics, left, tip, color); line(graphics, tip, right, color);
                    }
                    if (marker.presence() == MapPlayerMarker.Presence.INSIDE) {
                        var triangle = List.of(left, tip, right);
                        for (int y = (int) position.y() - 8; y <= position.y() + 8; y++) {
                            int start = Integer.MAX_VALUE, end = Integer.MIN_VALUE;
                            for (int x = (int) position.x() - 8; x <= position.x() + 8; x++) if (MapPolygons.contains(triangle, new MapPoint(x + 0.5, y + 0.5))) { start = Math.min(start, x); end = Math.max(end, x); }
                            if (start <= end) graphics.fill(start, y, end + 1, y + 1, color);
                        }
                        line(graphics, left, right, color); line(graphics, position, tip, color);
                    } else if (marker.presence() == MapPlayerMarker.Presence.UNCONFIGURED) {
                        graphics.fill((int) position.x() - 1, (int) position.y() - 1, (int) position.x() + 2, (int) position.y() + 2, color);
                    }
                }
            }
        } finally { graphics.disableScissor(); }
    }

    private static void invertMarker(GuiGraphicsExtractor graphics, MapPoint position, MapPoint left, MapPoint tip,
            MapPoint right, MapPlayerMarker.Presence presence) {
        if (presence == MapPlayerMarker.Presence.UNCONFIGURED) {
            graphics.fill(RenderPipelines.GUI_INVERT, (int) position.x() - 1, (int) position.y() - 1,
                (int) position.x() + 2, (int) position.y() + 2, 0xFFFFFFFF);
            return;
        }
        var triangle = List.of(left, tip, right);
        // Emit each marker pixel once. Overlapping inverted strokes would cancel each other.
        for (int y = (int) position.y() - 8; y <= position.y() + 8; y++) {
            int start = Integer.MIN_VALUE;
            for (int x = (int) position.x() - 8; x <= (int) position.x() + 9; x++) {
                var pixel = new MapPoint(x + 0.5, y + 0.5);
                boolean visible = x <= (int) position.x() + 8 && (presence == MapPlayerMarker.Presence.INSIDE
                    ? MapPolygons.contains(triangle, pixel) : nearSegment(pixel, left, tip) || nearSegment(pixel, tip, right));
                if (visible && start == Integer.MIN_VALUE) start = x;
                if (!visible && start != Integer.MIN_VALUE) {
                    graphics.fill(RenderPipelines.GUI_INVERT, start, y, x, y + 1, 0xFFFFFFFF);
                    start = Integer.MIN_VALUE;
                }
            }
        }
    }

    private static boolean nearSegment(MapPoint pixel, MapPoint a, MapPoint b) {
        double dx = b.x() - a.x(), dy = b.y() - a.y();
        double t = Math.clamp(((pixel.x() - a.x()) * dx + (pixel.y() - a.y()) * dy) / (dx * dx + dy * dy), 0, 1);
        double x = pixel.x() - a.x() - t * dx, y = pixel.y() - a.y() - t * dy;
        return x * x + y * y <= 0.5;
    }

    private static synchronized List<MapElement> sortedLabels(MapDrawing drawing) {
        var labels = sortedLabels.get(drawing);
        if (labels != null) return labels;
        labels = drawing.elements().stream().sorted(Comparator.comparingInt(
            (MapElement element) -> ((MapElement.Label) element).style().priority()).reversed()).toList();
        sortedLabels.put(drawing, labels);
        while (sortedLabels.size() > 64) sortedLabels.remove(sortedLabels.keySet().iterator().next());
        return labels;
    }

    public static MapPoint markerPosition(MapPage page, MapCanvasTransform transform, MapPlayerMarker marker) {
        var min = transform.toScreen(new MapPoint(0, 0)); var max = transform.toScreen(new MapPoint(page.width(), page.height()));
        var position = transform.toScreen(marker.position());
        double insetX = Math.min(8, (max.x() - min.x()) / 2), insetY = Math.min(8, (max.y() - min.y()) / 2);
        return new MapPoint(Math.clamp(position.x(), min.x() + insetX, max.x() - insetX),
            Math.clamp(position.y(), min.y() + insetY, max.y() - insetY));
    }

    private static void label(GuiGraphicsExtractor graphics, MapCanvasTransform transform, MapElement element, MapPoint top, MapPoint bottom, List<UiRect> occupied) {
        if (!(element instanceof MapElement.Label label)) return;
        if (transform.scale() < label.style().minimumZoom() || transform.scale() > label.style().maximumZoom()) return;
        var font = Minecraft.getInstance().font;
        double factor = MapLabelLayout.canvasScale(transform.scale());
        if (label.position().x() > bottom.x() || label.position().x() + font.width(label.text()) * factor < top.x()
                || label.position().y() > bottom.y() || label.position().y() + font.lineHeight * factor < top.y()) return;
        var point = transform.toScreen(label.position());
        if (occupied != null) {
            double scale = MapLabelLayout.screenScale(transform.scale());
            var bounds = new UiRect((int) point.x() - 2, (int) point.y() - 2, (int) Math.ceil(point.x() + font.width(label.text()) * scale) + 2, (int) Math.ceil(point.y() + font.lineHeight * scale) + 2);
            if (occupied.stream().anyMatch(other -> bounds.left() < other.right() && bounds.right() > other.left() && bounds.top() < other.bottom() && bounds.bottom() > other.top())) return;
            occupied.add(bounds);
        }
        graphics.pose().pushMatrix(); graphics.pose().translate((float) point.x(), (float) point.y());
        graphics.pose().scale((float) MapLabelLayout.screenScale(transform.scale()), (float) MapLabelLayout.screenScale(transform.scale()));
        graphics.text(font, label.text(), 0, 0, label.color(), false); graphics.pose().popMatrix();
    }

    public static void outline(GuiGraphicsExtractor graphics, MapCanvasTransform transform, List<MapPoint> points, int color, boolean closed) {
        for (int i = 1; i < points.size(); i++) line(graphics, transform.toScreen(points.get(i - 1)), transform.toScreen(points.get(i)), color);
        if (closed && points.size() > 2) line(graphics, transform.toScreen(points.getLast()), transform.toScreen(points.getFirst()), color);
        for (var point : points) {
            var screen = transform.toScreen(point);
            var clip = graphics.scissorStack.peek();
            if (clip == null || !Double.isFinite(screen.x()) || !Double.isFinite(screen.y())
                    || screen.x() < clip.left() - 3 || screen.x() > clip.right() + 3 || screen.y() < clip.top() - 3 || screen.y() > clip.bottom() + 3) continue;
            graphics.fill((int) screen.x() - 2, (int) screen.y() - 2, (int) screen.x() + 3, (int) screen.y() + 3, color);
        }
    }

    public static void line(GuiGraphicsExtractor graphics, MapPoint a, MapPoint b, int color) {
        var clip = graphics.scissorStack.peek();
        if (clip == null) return;
        // Clip in double precision before stepping. Geographic overlays can be far off-page.
        double dxWorld = b.x() - a.x(), dyWorld = b.y() - a.y(), enter = 0, exit = 1;
        if (!Double.isFinite(a.x()) || !Double.isFinite(a.y()) || !Double.isFinite(dxWorld) || !Double.isFinite(dyWorld)) return;
        double[] p = {-dxWorld, dxWorld, -dyWorld, dyWorld};
        double[] q = {a.x() - clip.left(), clip.right() - a.x(), a.y() - clip.top(), clip.bottom() - a.y()};
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) { if (q[i] < 0) return; }
            else if (p[i] < 0) enter = Math.max(enter, q[i] / p[i]);
            else exit = Math.min(exit, q[i] / p[i]);
        }
        if (enter > exit) return;
        b = new MapPoint(a.x() + exit * dxWorld, a.y() + exit * dyWorld);
        a = new MapPoint(a.x() + enter * dxWorld, a.y() + enter * dyWorld);
        int x = (int) a.x(), y = (int) a.y(), endX = (int) b.x(), endY = (int) b.y();
        if (x == endX || y == endY) { graphics.fill(Math.min(x, endX), Math.min(y, endY), Math.max(x, endX) + 1, Math.max(y, endY) + 1, color); return; }
        // Clipping precedes stepping so off-screen coordinates cannot create unbounded work.
        net.methanium.veiled.map.cartography.raster.PixelPainting.visitLine(x, y, endX, endY,
            (cellX, cellY) -> graphics.fill(cellX, cellY, cellX + 1, cellY + 1, color));
    }
}
