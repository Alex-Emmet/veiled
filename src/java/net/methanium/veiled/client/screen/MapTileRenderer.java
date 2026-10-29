package net.methanium.veiled.client.screen;

import java.util.*;
import com.mojang.blaze3d.platform.NativeImage;
import net.methanium.veiled.map.cartography.*;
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
    private record Cached(DynamicTexture texture, long used) {}
    private final Map<PixelTile, Cached> textures = new IdentityHashMap<>();

    void render(GuiGraphicsExtractor graphics, PixelLayer pixels, MapCanvasTransform transform, MapPoint top, MapPoint bottom) {
        var scissor = graphics.scissorStack.peek(); if (scissor == null) return;
        long now = System.nanoTime();
        int left = Math.max(0, (int) Math.floor(top.x() / 32)), right = Math.min(255, (int) Math.ceil(bottom.x() / 32) - 1);
        int upper = Math.max(0, (int) Math.floor(top.y() / 32)), lower = Math.min(255, (int) Math.ceil(bottom.y() / 32) - 1);
        for (int y = upper; y <= lower; y++) for (int x = left; x <= right; x++) {
            var tile = pixels.tile(x, y); if (tile == null) continue;
            var cached = textures.get(tile);
            if (cached == null) {
                var image = new NativeImage(32, 32, false); int[] cells = tile.decode();
                for (int i = 0; i < cells.length; i++) image.setPixel(i % 32, i / 32, cells[i]);
                cached = new Cached(new DynamicTexture(() -> "Veiled cartography tile", image), now);
            }
            textures.put(tile, new Cached(cached.texture(), now));
            var a = transform.toScreen(new MapPoint(x * 32, y * 32));
            var b = transform.toScreen(new MapPoint((x + 1) * 32, (y + 1) * 32));
            graphics.guiRenderState.addGuiElement(new TileState(cached.texture(), a, b, new Matrix3x2f(graphics.pose()), scissor, scissor));
        }
    }

    void trim() {
        long cutoff = System.nanoTime() - 2_000_000_000L;
        var iterator = textures.values().iterator();
        while (iterator.hasNext()) { var cached = iterator.next(); if (cached.used() < cutoff) { cached.texture().close(); iterator.remove(); } }
    }
    void clear() { textures.values().forEach(cached -> cached.texture().close()); textures.clear(); }

    private record TileState(DynamicTexture texture, MapPoint a, MapPoint b, Matrix3x2fc pose,
            ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI_TEXTURED; }
        @Override public TextureSetup textureSetup() { return TextureSetup.singleTexture(texture.getTextureView(), texture.getSampler()); }
        @Override public void buildVertices(VertexConsumer vertices) {
            // Exact shared tile edges preserve nearest-neighbor sampling at fractional zoom.
            float left = MapCanvasRenderer.edge(a.x()), right = MapCanvasRenderer.edge(b.x()), top = MapCanvasRenderer.edge(a.y()), bottom = MapCanvasRenderer.edge(b.y());
            vertices.addVertexWith2DPose(pose, left, top).setUv(0, 0).setColor(-1);
            vertices.addVertexWith2DPose(pose, left, bottom).setUv(0, 1).setColor(-1);
            vertices.addVertexWith2DPose(pose, right, bottom).setUv(1, 1).setColor(-1);
            vertices.addVertexWith2DPose(pose, right, top).setUv(1, 0).setColor(-1);
        }
    }
}
