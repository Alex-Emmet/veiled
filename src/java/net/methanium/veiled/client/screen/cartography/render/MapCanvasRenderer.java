package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.TexturePreparationBudget;
import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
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
    private static final int LABEL_CANDIDATES = 512;
    static final int HOTSPOT_CANDIDATES = 512;
    private static final MapTileRenderer raster = new MapTileRenderer();
    private static final MapOverlayCache<MapElement> labels = new MapOverlayCache<>(MapOverlayIndex.Entry::label);
    private static final MapOverlayCache<MapHotspot> hotspots = new MapOverlayCache<>(MapOverlayIndex.Entry::hotspot);
    private static final MapOverlayCache<MapHotspot> hotspotHits = new MapOverlayCache<>(MapOverlayIndex.Entry::hotspot);
    private static final MapOverlayCache<MapWorldRegion> regions = new MapOverlayCache<>(MapOverlayIndex.Entry::region);
    private static final Comparator<MapHotspot> HOTSPOT_PRIORITY = Comparator.comparingInt(MapHotspot::priority).reversed()
        .thenComparing(MapHotspot::id);
    private static final MapLabelMeasurements measurements = new MapLabelMeasurements();
    private static TexturePreparationBudget textureBudget = new TexturePreparationBudget(12);

    private static PixelLayer previewSource, previewPixels;
    private static List<PixelSpan> previewGesture = List.of();
    private static long previewUsed;

    public static void beginFrame() {
        textureBudget = new TexturePreparationBudget(12);
        measurements.beginFrame();
    }

    public static void trimTextures() {
        raster.trim();
        if (System.nanoTime() - previewUsed > 2_000_000_000L) { previewSource = previewPixels = null; previewGesture = List.of(); }
    }

    public static void clearTextures() {
        raster.clear();
        labels.clear();
        hotspots.clear();
        hotspotHits.clear();
        regions.clear();
        previewSource = previewPixels = null;
        previewGesture = List.of();
    }

    public static void releaseDocument(CartographyDefinition document) {
        for (var page : document.pages()) {
            raster.release(page.drawing().pixels());
            releaseOverlays(page);
        }
    }

    public static void releaseOverlays(MapPage page) {
        labels.release(page.drawing().elements());
        hotspots.release(page.hotspots());
        hotspotHits.release(page.hotspots());
        regions.release(page.worldRegions());
    }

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
        render(graphics, page, transform, options, viewport, paintMask, null);
    }

    public static void render(GuiGraphicsExtractor graphics, MapPage page, MapCanvasTransform transform, MapRenderOptions options,
            UiRect viewport, List<UiRect> paintMask, java.util.function.Function<RasterPageAddress, PixelTile> remoteRaster) {
        render(graphics, page, transform, options, viewport, paintMask, remoteRaster, null);
    }

    public static void render(GuiGraphicsExtractor graphics, MapPage page, MapCanvasTransform transform, MapRenderOptions options,
            UiRect viewport, List<UiRect> paintMask, java.util.function.Function<RasterPageAddress, PixelTile> remoteRaster,
            MapHotspotOutlines streamedHotspots) {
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
            var rasterTop = new MapPoint(Math.max(0, top.x()), Math.max(0, top.y()));
            var rasterBottom = new MapPoint(Math.min(page.width(), bottom.x()), Math.min(page.height(), bottom.y()));
            raster.render(graphics, pixels, transform, rasterTop, rasterBottom, textureBudget, viewport, paintMask, remoteRaster);
            graphics.nextStratum();
            var scissor = graphics.scissorStack.peek();
            if (scissor != null && options.showGrid() && options.gridOpacity() > 0 && transform.scale() >= 4)
                graphics.guiRenderState.addGuiElement(new GridState(page, transform, top, bottom, options.gridOpacity() << 24 | 0x493426,
                    new Matrix3x2f(graphics.pose()), scissor, scissor));
            graphics.nextStratum();
            renderLabels(graphics, page, transform, options, top, bottom);
            graphics.nextStratum();
            if (streamedHotspots == null) renderHotspots(graphics, page, transform, options, top, bottom);
            else if (options.showHotspots()) streamedHotspots.render(graphics);
            if (options.highlightedHotspot() != null)
                outline(graphics, transform, options.highlightedHotspot().polygon(), 0xFFE46820, true);
            if (options.showHotspots()) {
                outline(graphics, transform, options.polygon(), 0xFFE46820, false);
            }
            var player = options.player();
            var playerMarker = options.marker();
            var marker = playerMarker == null && player != null
                ? playerMarker(page, player.getX(), player.getY(), player.getZ(), player.getYRot()) : playerMarker;
            if (marker != null) {
                graphics.nextStratum();
                // Markers keep a fixed screen size, even when the page is smaller than the arrow.
                graphics.disableScissor();
                graphics.enableScissor(viewport.left(), viewport.top(), viewport.right(), viewport.bottom());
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

    private static void renderLabels(GuiGraphicsExtractor graphics, MapPage page, MapCanvasTransform transform,
            MapRenderOptions options, MapPoint top, MapPoint bottom) {
        var preview = (MapElement.Label) options.preview();
        var source = page.drawing().elements();
        if (source.isEmpty() && preview == null) return;

        var client = Minecraft.getInstance();
        var font = client.font;
        long epoch = measurements.use(client);
        var occupied = options.declutterLabels() && transform.scale() < 1 ? new LabelOcclusionGrid() : null;
        var work = new LabelDrawBudget();
        var index = labels.select(source);
        if (index == null) {
            if (preview != null) label(graphics, transform, preview, top, bottom, null, measurements.width(preview.text()), font, work);
            return;
        }

        double factor = MapLabelLayout.canvasScale(transform.scale());
        var candidates = index.visible(top, bottom, transform.scale(), factor, font.lineHeight * factor, epoch, LABEL_CANDIDATES);
        int selected = index.ordinal(options.selectedId()), replacement = preview == null ? -1 : index.ordinal(preview.id());
        labels.request(candidates, selected);
        boolean replaced = false;
        for (int ordinal : candidates) {
            if (!replaced && replacement >= 0 && index.compare(replacement, ordinal) <= 0) {
                label(graphics, transform, preview, top, bottom, occupied, measurements.width(preview.text()), font, work);
                replaced = true;
            }
            if (ordinal == replacement) continue;

            var row = (MapElement.Label) labels.row(ordinal);
            // A pending higher-priority label can still occupy space used by lower-priority labels.
            if (row == null) break;
            Integer width = measurements.width(row.text());
            if (width == null) break;
            index.measured(ordinal, width, epoch);
            label(graphics, transform, row, top, bottom, occupied, width, font, work);
        }
        if (preview != null && !replaced)
            label(graphics, transform, preview, top, bottom, replacement < 0 ? null : occupied, measurements.width(preview.text()), font, work);

        var selection = selected < 0 ? null : replacement == selected ? preview : labels.row(selected);
        if (selection != null) outline(graphics, transform, CartographyValidator.points(selection), 0xFF367FA0, false);
    }

    private static void renderHotspots(GuiGraphicsExtractor graphics, MapPage page, MapCanvasTransform transform,
            MapRenderOptions options, MapPoint top, MapPoint bottom) {
        if (!options.showHotspots() && options.selectedId() == null) return;
        var index = hotspots.select(page.hotspots());
        if (index == null) return;
        double handle = 3 / transform.scale();
        var candidates = options.showHotspots() ? index.visible(new MapPoint(top.x() - handle, top.y() - handle),
            new MapPoint(bottom.x() + handle, bottom.y() + handle), transform.scale(), 0, 0, 0, HOTSPOT_CANDIDATES) : List.<Integer>of();
        int selected = index.ordinal(options.selectedId());
        hotspots.request(candidates, selected);
        for (int ordinal : candidates) {
            var hotspot = hotspots.row(ordinal);
            if (hotspot != null && (options.highlightedHotspot() == null || !options.highlightedHotspot().id().equals(hotspot.id())))
                outline(graphics, transform, hotspot.polygon(), ordinal == selected ? 0xFFE46820 : 0xAA367FA0, true);
        }
        if (selected >= 0 && !candidates.contains(selected)) {
            var hotspot = hotspots.row(selected);
            if (hotspot != null) outline(graphics, transform, hotspot.polygon(), 0xFFE46820, true);
        }
    }

    private static final class LabelDrawBudget {
        int labels = 256;
        int characters = 16 * 1024;
    }

    public static MapHotspot hitHotspot(MapPage page, MapPoint point, boolean immediate) {
        var source = page.hotspots();
        if (source.isEmpty()) return null;

        var index = hotspotHits.select(source);
        if (index == null) return immediate ? MapPolygons.hit(source, point) : null;

        var candidates = index.visible(point, point, 0, 0, 0, 0, HOTSPOT_CANDIDATES);
        hotspotHits.request(candidates, -1);
        MapHotspot best = null;
        for (int ordinal : candidates) {
            var hotspot = hotspotHits.row(ordinal);
            if (hotspot == null) {
                if (!immediate) return null;
                hotspot = source.get(ordinal);
            }
            if (MapPolygons.contains(hotspot.polygon(), point)
                    && (best == null || HOTSPOT_PRIORITY.compare(hotspot, best) < 0)) best = hotspot;
        }
        return best;
    }

    public static MapPlayerMarker playerMarker(MapPage page, double x, double y, double z, double yaw) {
        if (page.worldRegions().isEmpty()) return MapPlayerMarker.of(page, x, z, yaw, MapPlayerMarker.Presence.UNCONFIGURED);

        var index = regions.select(page.worldRegions());
        if (index == null) return null;

        var point = new MapPoint(x, z);
        var candidates = index.visible(point, point, y, 0, 0, 0, CartographyLimits.WORLD_REGIONS);
        regions.request(candidates, -1);
        for (int ordinal : candidates) {
            var region = regions.row(ordinal);
            if (region == null) return null;
            if (region.contains(x, y, z)) return MapPlayerMarker.of(page, x, z, yaw, MapPlayerMarker.Presence.INSIDE);
        }
        return MapPlayerMarker.of(page, x, z, yaw, MapPlayerMarker.Presence.OUTSIDE);
    }

    public static MapPoint markerPosition(MapPage page, MapCanvasTransform transform, MapPlayerMarker marker) {
        var min = transform.toScreen(new MapPoint(0, 0)); var max = transform.toScreen(new MapPoint(page.width(), page.height()));
        var position = transform.toScreen(marker.position());
        double insetX = Math.min(8, (max.x() - min.x()) / 2), insetY = Math.min(8, (max.y() - min.y()) / 2);
        return new MapPoint(Math.clamp(position.x(), min.x() + insetX, max.x() - insetX),
            Math.clamp(position.y(), min.y() + insetY, max.y() - insetY));
    }

    private static void label(GuiGraphicsExtractor graphics, MapCanvasTransform transform, MapElement.Label label,
            MapPoint top, MapPoint bottom, LabelOcclusionGrid occupied, Integer width, Font font, LabelDrawBudget work) {
        int length = label.text().length();
        if (width == null || work.labels == 0 || work.characters < length) return;
        if (!MapLabelLayout.visible(label, top, bottom, transform.scale(), width, font.lineHeight)) return;

        var point = transform.toScreen(label.position());
        double scale = MapLabelLayout.screenScale(transform.scale());
        if (occupied != null) {
            var bounds = new UiRect((int) point.x() - 2, (int) point.y() - 2,
                (int) Math.ceil(point.x() + width * scale) + 2, (int) Math.ceil(point.y() + font.lineHeight * scale) + 2);
            if (!occupied.admit(bounds)) return;
        }
        work.labels--;
        work.characters -= length;
        graphics.pose().pushMatrix(); graphics.pose().translate((float) point.x(), (float) point.y());
        graphics.pose().scale((float) scale, (float) scale);
        graphics.text(font, label.text(), 0, 0, label.color(), false); graphics.pose().popMatrix();
    }

    public static void outline(GuiGraphicsExtractor graphics, MapCanvasTransform transform, List<MapPoint> points, int color, boolean closed) {
        var clip = graphics.scissorStack.peek();
        if (clip == null) return;
        outlinePixels(transform, points, closed, clip, (left, top, right, bottom) -> graphics.fill(left, top, right, bottom, color));
    }

    @FunctionalInterface
    interface Fill { void accept(int left, int top, int right, int bottom); }

    static void outlinePixels(MapCanvasTransform transform, List<MapPoint> points, boolean closed, ScreenRectangle clip, Fill fill) {
        for (int i = 1; i < points.size(); i++)
            linePixels(transform.toScreen(points.get(i - 1)), transform.toScreen(points.get(i)), clip, fill);
        if (closed && points.size() > 2)
            linePixels(transform.toScreen(points.getLast()), transform.toScreen(points.getFirst()), clip, fill);
        for (var point : points) {
            var screen = transform.toScreen(point);
            if (!Double.isFinite(screen.x()) || !Double.isFinite(screen.y())
                    || screen.x() < clip.left() - 3 || screen.x() > clip.right() + 3 || screen.y() < clip.top() - 3 || screen.y() > clip.bottom() + 3) continue;
            fill.accept((int) screen.x() - 2, (int) screen.y() - 2, (int) screen.x() + 3, (int) screen.y() + 3);
        }
    }

    public static void line(GuiGraphicsExtractor graphics, MapPoint a, MapPoint b, int color) {
        var clip = graphics.scissorStack.peek();
        if (clip == null) return;
        linePixels(a, b, clip, (left, top, right, bottom) -> graphics.fill(left, top, right, bottom, color));
    }

    private static void linePixels(MapPoint a, MapPoint b, ScreenRectangle clip, Fill fill) {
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
        if (x == endX || y == endY) {
            fill.accept(Math.min(x, endX), Math.min(y, endY), Math.max(x, endX) + 1, Math.max(y, endY) + 1);
            return;
        }
        // Clipping precedes stepping so off-screen coordinates cannot create unbounded work.
        net.methanium.veiled.map.cartography.raster.PixelPainting.visitLine(x, y, endX, endY,
            (cellX, cellY) -> fill.accept(cellX, cellY, cellX + 1, cellY + 1));
    }
}
