package net.methanium.veiled.client.screen.cartography.render;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.BitSet;
import java.util.List;
import net.methanium.veiled.client.screen.widgets.GuiTextureLease;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelPainting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.joml.Matrix3x2f;

public final class MapHotspotOutlines implements AutoCloseable {
    private static final int OUTLINE_COLOR = 0xAA367FA0;

    private final MapCanvasTransform transform;
    private final ScreenRectangle clip;
    private final int width;
    private final int height;
    private final BitSet pixels = new BitSet();
    private DynamicTexture texture;
    private GuiTextureLease lease;
    private boolean dirty;

    public MapHotspotOutlines(MapCanvasTransform transform, UiRect viewport, int pageWidth, int pageHeight) {
        this.transform = transform;
        var first = transform.toScreen(new MapPoint(0, 0));
        var last = transform.toScreen(new MapPoint(pageWidth, pageHeight));
        int left = Math.max(viewport.left(), (int) Math.floor(first.x()));
        int top = Math.max(viewport.top(), (int) Math.floor(first.y()));
        width = Math.max(0, Math.min(viewport.right(), (int) Math.ceil(last.x())) - left);
        height = Math.max(0, Math.min(viewport.bottom(), (int) Math.ceil(last.y())) - top);
        clip = new ScreenRectangle(left, top, width, height);
    }

    public void add(List<MapPoint> polygon) {
        if (width == 0 || height == 0) return;
        MapCanvasRenderer.outlinePixels(transform, polygon, true, clip, this::fill);
    }

    private void fill(int left, int top, int right, int bottom) {
        int x0 = Math.max(0, left - clip.left());
        int x1 = Math.min(width, right - clip.left());
        if (x0 >= x1) return;
        int y1 = Math.min(height, bottom - clip.top());
        for (int y = Math.max(0, top - clip.top()); y < y1; y++) {
            int row = y * width;
            if (pixels.nextClearBit(row + x0) < row + x1) {
                pixels.set(row + x0, row + x1);
                dirty = true;
            }
        }
    }

    void render(GuiGraphicsExtractor graphics) {
        var scissor = graphics.scissorStack.peek();
        if (scissor == null || pixels.isEmpty()) return;
        if (dirty) upload();
        lease.retainFor(graphics.guiRenderState);
        graphics.guiRenderState.addGuiElement(new MapTileRenderer.TextureState(texture,
            new MapPoint(clip.left(), clip.top()), new MapPoint(clip.right(), clip.bottom()), null,
            new Matrix3x2f(graphics.pose()), scissor, scissor));
    }

    private void upload() {
        var image = new NativeImage(width, height, true);
        DynamicTexture next;
        try {
            visitPixels((x, y) -> image.setPixel(x, y, OUTLINE_COLOR));
            next = new DynamicTexture(() -> "Veiled cartography hotspot outlines", image);
        } catch (RuntimeException | Error failure) {
            image.close();
            throw failure;
        }
        close();
        texture = next;
        lease = new GuiTextureLease(next::close);
        dirty = false;
    }

    void visitPixels(PixelPainting.CellConsumer consumer) {
        for (int index = pixels.nextSetBit(0); index >= 0; index = pixels.nextSetBit(index + 1))
            consumer.accept(index % width, index / width);
    }

    @Override public void close() {
        if (lease != null) lease.release();
        texture = null;
        lease = null;
    }
}
