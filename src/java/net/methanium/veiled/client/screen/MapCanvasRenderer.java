package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.map.cartography.*;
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
    private static final MapRasterCache raster = new MapRasterCache();
    record RasterState(List<PixelSpan> spans, MapCanvasTransform transform, MapPoint top, MapPoint bottom,
            Matrix3x2fc pose, ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public void buildVertices(VertexConsumer vertices) {
            for (var span : spans) {
                if (span.y() + 1 <= top.y() || span.y() >= bottom.y() || span.x() + span.length() <= top.x() || span.x() >= bottom.x()) continue;
                var a = transform.toScreen(new MapPoint(span.x(), span.y())); var b = transform.toScreen(new MapPoint(span.x() + span.length(), span.y() + 1));
                float left = (float) Math.floor(a.x()), right = (float) Math.ceil(b.x()), upper = (float) Math.floor(a.y()), lower = (float) Math.ceil(b.y());
                vertices.addVertexWith2DPose(pose, left, upper).setColor(span.color());
                vertices.addVertexWith2DPose(pose, left, lower).setColor(span.color());
                vertices.addVertexWith2DPose(pose, right, lower).setColor(span.color());
                vertices.addVertexWith2DPose(pose, right, upper).setColor(span.color());
            }
        }
    }

    public static void render(GuiGraphicsExtractor graphics, MapPage page, MapCanvasTransform transform, MapRenderOptions options, UiRect viewport) {
        MapPoint min = transform.toScreen(new MapPoint(0, 0)), max = transform.toScreen(new MapPoint(page.width(), page.height()));
        if (min.x() >= viewport.right() || min.y() >= viewport.bottom() || max.x() <= viewport.left() || max.y() <= viewport.top()) return;
        graphics.enableScissor(Math.max(viewport.left(), (int) Math.floor(min.x())), Math.max(viewport.top(), (int) Math.floor(min.y())),
            Math.min(viewport.right(), (int) Math.ceil(max.x())), Math.min(viewport.bottom(), (int) Math.ceil(max.y())));
        try {
            var top = transform.toCanvas(viewport.left(), viewport.top()); var bottom = transform.toCanvas(viewport.right(), viewport.bottom());
            var runs = raster.visible(page.drawing().pixels(), top, bottom);
            var scissor = graphics.scissorStack.peek();
            if (scissor != null && !runs.isEmpty()) graphics.guiRenderState.addGuiElement(new RasterState(runs, transform, top, bottom,
                new Matrix3x2f(graphics.pose()), scissor, scissor));
            // Erasing previews cover the committed raster with the paper's base color.
            if (scissor != null && !options.gesture().isEmpty()) {
                var overlay = options.gesture().stream().map(span -> span.color() == 0
                    ? new PixelSpan(span.x(), span.y(), span.length(), 0xFFFCFCF2) : span).toList();
                graphics.guiRenderState.addGuiElement(new RasterState(overlay, transform, top, bottom,
                    new Matrix3x2f(graphics.pose()), scissor, scissor));
            }
            if (options.showGrid() && transform.scale() >= 4) {
                for (int x = Math.max(0, (int) top.x()); x <= Math.min(page.width(), (int) Math.ceil(bottom.x())); x++) {
                    var a = transform.toScreen(new MapPoint(x, 0));
                    graphics.fill((int) a.x(), (int) min.y(), (int) a.x() + 1, (int) Math.ceil(max.y()), 0x30493426);
                }
                for (int y = Math.max(0, (int) top.y()); y <= Math.min(page.height(), (int) Math.ceil(bottom.y())); y++) {
                    var a = transform.toScreen(new MapPoint(0, y));
                    graphics.fill((int) min.x(), (int) a.y(), (int) Math.ceil(max.x()), (int) a.y() + 1, 0x30493426);
                }
            }
            boolean previewPresent = false;
            for (var element : page.drawing().elements()) {
                var rendered = options.preview() != null && options.preview().id().equals(element.id()) ? options.preview() : element;
                previewPresent |= rendered == options.preview();
                label(graphics, transform, rendered, top, bottom);
                if (element.id().equals(options.selectedId())) outline(graphics, transform, CartographyValidator.points(rendered), 0xFF367FA0, false);
            }
            if (options.preview() != null && !previewPresent) label(graphics, transform, options.preview(), top, bottom);
            for (var hotspot : page.hotspots()) if (options.showHotspots() || hotspot.id().equals(options.selectedId()))
                outline(graphics, transform, hotspot.polygon(), hotspot.id().equals(options.selectedId()) ? 0xFFE46820 : 0xAA367FA0, true);
            if (options.showHotspots()) {
                outline(graphics, transform, options.polygon(), 0xFFE46820, false);
            }
            var player = options.player();
            if (player != null) {
                // Markers keep a fixed screen size, even when the page is smaller than the arrow.
                graphics.disableScissor();
                graphics.enableScissor(viewport.left(), viewport.top(), viewport.right(), viewport.bottom());
                var marker = MapPlayerMarker.of(page, player.getX(), player.getY(), player.getZ(), player.getYRot());
                var position = markerPosition(page, transform, marker);
                int color = marker.presence() == MapPlayerMarker.Presence.OUTSIDE ? 0xFFB35424 : 0xFF2F6983;
                double angle = marker.heading(), dx = Math.cos(angle), dy = Math.sin(angle);
                var tip = new MapPoint(position.x() + dx * 7, position.y() + dy * 7);
                var left = new MapPoint(position.x() - dx * 4 - dy * 4, position.y() - dy * 4 + dx * 4);
                var right = new MapPoint(position.x() - dx * 4 + dy * 4, position.y() - dy * 4 - dx * 4);
                line(graphics, left, tip, color); line(graphics, tip, right, color);
                if (marker.presence() == MapPlayerMarker.Presence.INSIDE) {
                    line(graphics, left, right, color); line(graphics, position, tip, color);
                } else if (marker.presence() == MapPlayerMarker.Presence.UNCONFIGURED) {
                    graphics.fill((int) position.x() - 1, (int) position.y() - 1, (int) position.x() + 2, (int) position.y() + 2, color);
                }
            }
        } finally { graphics.disableScissor(); }
    }

    static MapPoint markerPosition(MapPage page, MapCanvasTransform transform, MapPlayerMarker marker) {
        var min = transform.toScreen(new MapPoint(0, 0)); var max = transform.toScreen(new MapPoint(page.width(), page.height()));
        var position = transform.toScreen(marker.position());
        double insetX = Math.min(8, (max.x() - min.x()) / 2), insetY = Math.min(8, (max.y() - min.y()) / 2);
        return new MapPoint(Math.clamp(position.x(), min.x() + insetX, max.x() - insetX),
            Math.clamp(position.y(), min.y() + insetY, max.y() - insetY));
    }

    private static void label(GuiGraphicsExtractor graphics, MapCanvasTransform transform, MapElement element, MapPoint top, MapPoint bottom) {
        if (!(element instanceof MapElement.Label label)) return;
        var font = Minecraft.getInstance().font;
        double factor = MapLabelLayout.canvasScale(transform.scale());
        if (label.position().x() > bottom.x() || label.position().x() + font.width(label.text()) * factor < top.x()
                || label.position().y() > bottom.y() || label.position().y() + font.lineHeight * factor < top.y()) return;
        var point = transform.toScreen(label.position());
        graphics.pose().pushMatrix(); graphics.pose().translate((float) point.x(), (float) point.y());
        graphics.pose().scale((float) MapLabelLayout.screenScale(transform.scale()), (float) MapLabelLayout.screenScale(transform.scale()));
        graphics.text(font, label.text(), 0, 0, label.color(), false); graphics.pose().popMatrix();
    }

    static void outline(GuiGraphicsExtractor graphics, MapCanvasTransform transform, List<MapPoint> points, int color, boolean closed) {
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

    static void line(GuiGraphicsExtractor graphics, MapPoint a, MapPoint b, int color) {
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
        int dx = Math.abs(endX - x), dy = -Math.abs(endY - y), sx = x < endX ? 1 : -1, sy = y < endY ? 1 : -1, error = dx + dy;
        // Interactive overlays are stepped too. Painted geometry never uses rotated quads.
        while (true) {
            graphics.fill(x, y, x + 1, y + 1, color);
            if (x == endX && y == endY) break;
            int twice = 2 * error;
            if (twice >= dy) { error += dy; x += sx; }
            if (twice <= dx) { error += dx; y += sy; }
        }
    }
}
