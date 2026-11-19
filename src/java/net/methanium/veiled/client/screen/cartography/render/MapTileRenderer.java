package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.GuiTextureLease;
import net.methanium.veiled.client.screen.widgets.IdentityLru;
import net.methanium.veiled.client.screen.widgets.TexturePreparationBudget;
import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import com.mojang.blaze3d.platform.NativeImage;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/** Nearest-neighbor tile textures are reused across immutable drawing revisions. */
final class MapTileRenderer {
    private static final long TILE_BYTES = (long) PixelTile.SIZE * PixelTile.SIZE * Integer.BYTES;
    private static final long RETAINED_BYTES = 32L * 1024 * 1024;
    private static final class Cached {
        final DynamicTexture texture;
        final GuiTextureLease lease;
        Cached(DynamicTexture texture, GuiTextureLease lease) { this.texture = texture; this.lease = lease; }
    }
    private final IdentityLru<PixelTile, Cached> textures = new IdentityLru<>();
    private final java.util.concurrent.atomic.AtomicLong residentBytes = new java.util.concurrent.atomic.AtomicLong();
    private PixelLayer visiblePixels;
    private MapPoint visibleTop, visibleBottom;
    private List<MapPoint> visibleTiles = List.of();
    private long hits, misses, creations, evictions;

    void render(GuiGraphicsExtractor graphics, PixelLayer pixels, MapCanvasTransform transform, MapPoint top, MapPoint bottom,
            TexturePreparationBudget budget) {
        render(graphics, pixels, transform, top, bottom, budget, null);
    }

    void render(GuiGraphicsExtractor graphics, PixelLayer pixels, MapCanvasTransform transform, MapPoint top, MapPoint bottom,
            TexturePreparationBudget budget, List<UiRect> paintMask) {
        var scissor = graphics.scissorStack.peek(); if (scissor == null) return;
        long now = System.nanoTime();
        int left = Math.max(0, (int) Math.floor(top.x() / 32)), right = Math.min(255, (int) Math.ceil(bottom.x() / 32) - 1);
        int upper = Math.max(0, (int) Math.floor(top.y() / 32)), lower = Math.min(255, (int) Math.ceil(bottom.y() / 32) - 1);
        if (visiblePixels != pixels || !top.equals(visibleTop) || !bottom.equals(visibleBottom)) {
            var visible = new ArrayList<MapPoint>();
            for (int y = upper; y <= lower; y++) for (int x = left; x <= right; x++)
                if (pixels.tile(x, y) != null) visible.add(new MapPoint(x, y));
            double centerX = (top.x() + bottom.x()) / 2, centerY = (top.y() + bottom.y()) / 2;
            visible.sort(Comparator.comparingDouble(point -> Math.pow(point.x() * 32 + 16 - centerX, 2) + Math.pow(point.y() * 32 + 16 - centerY, 2)));
            visiblePixels = pixels; visibleTop = top; visibleBottom = bottom; visibleTiles = visible;
        }
        for (var coordinate : visibleTiles) {
            int x = (int) coordinate.x(), y = (int) coordinate.y();
            var tile = pixels.tile(x, y);
            var cached = textures.get(tile, now);
            if (cached == null) {
                misses++;
                if (residentBytes.get() + TILE_BYTES > RETAINED_BYTES) {
                    var oldest = textures.oldest();
                    if (oldest != null) { textures.remove(oldest.key()).lease.release(); evictions++; }
                    continue;
                }
                if (!budget.tryAcquire()) continue;
                var image = new NativeImage(32, 32, false);
                DynamicTexture texture;
                try {
                    int[] cells = tile.decode();
                    for (int i = 0; i < cells.length; i++) image.setPixel(i % 32, i / 32, cells[i]);
                    texture = new DynamicTexture(() -> "Veiled cartography tile", image);
                } catch (RuntimeException | Error failure) { image.close(); throw failure; }
                residentBytes.addAndGet(TILE_BYTES);
                var lease = new GuiTextureLease(() -> {
                    try { texture.close(); } finally { residentBytes.addAndGet(-TILE_BYTES); }
                });
                cached = new Cached(texture, lease);
                textures.put(tile, cached, now); creations++;
            } else {
                hits++;
            }
            var a = transform.toScreen(new MapPoint(x * 32, y * 32));
            var b = transform.toScreen(new MapPoint((x + 1) * 32, (y + 1) * 32));
            List<UiRect> clips = paintMask == null ? null : paintMask.stream().filter(rect ->
                rect.left() < b.x() && rect.right() > a.x() && rect.top() < b.y() && rect.bottom() > a.y()
                    && rect.left() < scissor.right() && rect.right() > scissor.left()
                    && rect.top() < scissor.bottom() && rect.bottom() > scissor.top()).toList();
            cached.lease.retainFor(graphics.guiRenderState);
            graphics.guiRenderState.addGuiElement(new TileState(cached.texture, a, b, clips, new Matrix3x2f(graphics.pose()), scissor, scissor));
        }
    }

    void trim() {
        long started = ClientDiagnostics.start();
        long cachedEntries = 0;
        try {
            long cutoff = System.nanoTime() - 120_000_000_000L;
            long bytes = (long) textures.size() * TILE_BYTES;
            var slice = new net.methanium.veiled.client.performance.WorkSlice(64, 1_000_000L, System::nanoTime);
            while (textures.oldest() != null && slice.tryAcquire()) {
                var entry = textures.oldest();
                cachedEntries++;
                if (bytes <= RETAINED_BYTES && entry.touched() >= cutoff) break;
                textures.remove(entry.key()).lease.release(); bytes -= TILE_BYTES; evictions++;
            }
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.MAP_TEXTURE_MAINTENANCE, started, cachedEntries);
        }
    }
    void clear() {
        while (textures.oldest() != null) textures.remove(textures.oldest().key()).lease.release();
        visiblePixels = null; visibleTop = visibleBottom = null; visibleTiles = List.of();
    }
    void release(PixelLayer pixels) {
        if (visiblePixels == pixels) { visiblePixels = null; visibleTiles = List.of(); }
        for (var tile : pixels.tiles()) {
            var cached = textures.remove(tile);
            if (cached != null) { cached.lease.release(); evictions++; }
        }
    }
    int cachedTextures() { return textures.size(); }
    long estimatedBytes() { return (long) textures.size() * TILE_BYTES; }
    long[] statistics() { return new long[] {hits, misses, creations, evictions}; }

    private record TileState(DynamicTexture texture, MapPoint a, MapPoint b, List<UiRect> clips, Matrix3x2fc pose,
            ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI_TEXTURED; }
        @Override public TextureSetup textureSetup() { return TextureSetup.singleTexture(texture.getTextureView(), texture.getSampler()); }
        @Override public void buildVertices(VertexConsumer vertices) {
            // Exact shared tile edges preserve nearest-neighbor sampling at fractional zoom.
            float left = MapCanvasRenderer.edge(a.x()), right = MapCanvasRenderer.edge(b.x()), top = MapCanvasRenderer.edge(a.y()), bottom = MapCanvasRenderer.edge(b.y());
            if (clips == null) quad(vertices, left, top, right, bottom, left, top, right, bottom);
            else for (var clip : clips) quad(vertices, Math.max(left, clip.left()), Math.max(top, clip.top()),
                Math.min(right, clip.right()), Math.min(bottom, clip.bottom()), left, top, right, bottom);
        }
        private void quad(VertexConsumer vertices, float left, float top, float right, float bottom,
                float tileLeft, float tileTop, float tileRight, float tileBottom) {
            if (left >= right || top >= bottom) return;
            float u0 = (left - tileLeft) / (tileRight - tileLeft), u1 = (right - tileLeft) / (tileRight - tileLeft);
            float v0 = (top - tileTop) / (tileBottom - tileTop), v1 = (bottom - tileTop) / (tileBottom - tileTop);
            vertices.addVertexWith2DPose(pose, left, top).setUv(u0, v0).setColor(-1);
            vertices.addVertexWith2DPose(pose, left, bottom).setUv(u0, v1).setColor(-1);
            vertices.addVertexWith2DPose(pose, right, bottom).setUv(u1, v1).setColor(-1);
            vertices.addVertexWith2DPose(pose, right, top).setUv(u1, v0).setColor(-1);
        }
    }
}
