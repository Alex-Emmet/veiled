package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;

import net.methanium.veiled.client.screen.widgets.GuiTextureLease;
import net.methanium.veiled.client.screen.widgets.IdentityLru;
import net.methanium.veiled.client.screen.widgets.TexturePreparationBudget;
import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import com.mojang.blaze3d.platform.NativeImage;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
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
public final class MapTileRenderer {
    private static final long TILE_BYTES = 2L * PixelTile.SIZE * PixelTile.SIZE * Integer.BYTES;
    private static final long RETAINED_BYTES = 32L * 1024 * 1024;
    private static final long PAGE_BYTES = 16L * 1024 * 1024;
    private static final int PAGE_ENTRIES = 4096;
    private static final int VIEW_ENTRIES = 32;

    private record Cached(DynamicTexture texture, GuiTextureLease lease) {}
    private record Page(MapRasterPages.Coordinate coordinate, PixelTile tile) {
        long bytes() { return 96L + (tile == null ? 0 : tile.encodedBytes()); }
    }

    private record PageKey(View view, MapRasterPages.Coordinate coordinate) {}
    private record Read(long generation, WorldIoExecutor.CancellableSubmission<List<Page>> work) {}

    private static final class View {
        PixelLayer pixels;
        MapRasterPages.Window window;
        List<MapRasterPages.Coordinate> visible = List.of();
        Read pending;
        long generation;
    }

    private final IdentityLru<PixelTile, Cached> textures = new IdentityLru<>();
    private final AtomicLong residentBytes = new AtomicLong();
    private final LinkedHashMap<PageKey, Page> pages = new LinkedHashMap<>(16, 0.75f, true);
    private final LinkedHashMap<UiRect, View> views = new LinkedHashMap<>(16, 0.75f, true);
    private long pageBytes;
    private long hits, misses, creations, evictions;

    void render(GuiGraphicsExtractor graphics, PixelLayer pixels, MapCanvasTransform transform, MapPoint top, MapPoint bottom,
            TexturePreparationBudget budget, UiRect viewport, List<UiRect> paintMask,
            java.util.function.Function<RasterPageAddress, PixelTile> remote) {
        var scissor = graphics.scissorStack.peek();
        if (scissor == null) return;

        long now = System.nanoTime();
        var view = select(viewport, pixels, MapRasterPages.window(top, bottom, transform.scale()));
        acceptRead(view);
        boolean direct = pixels.resident() && view.window.detail() == 0;
        int sourceTiles = 1 << Math.min(view.window.detail(), 5);
        int requestSize = Math.clamp(128 / (sourceTiles * sourceTiles), 1, 32);
        var missing = new ArrayList<MapRasterPages.Coordinate>(requestSize);
        for (var coordinate : view.visible) {
            PixelTile tile;
            if (remote != null) {
                tile = remote.apply(new RasterPageAddress(coordinate.x(), coordinate.y(), coordinate.detail()));
            } else if (direct) {
                tile = pixels.tile(coordinate.x(), coordinate.y());
            } else {
                var page = pages.get(new PageKey(view, coordinate));
                if (page == null) {
                    if (view.pending == null && missing.size() < requestSize) missing.add(coordinate);
                    continue;
                }
                tile = page.tile();
            }
            if (tile == null) continue;
            var cached = textures.get(tile, now);
            if (cached == null) {
                misses++;
                if (!budget.tryAcquire()) continue;
                if (residentBytes.get() + TILE_BYTES > RETAINED_BYTES) {
                    var oldest = textures.oldest();
                    if (oldest != null) { textures.remove(oldest.key()).lease.release(); evictions++; }
                    continue;
                }
                var image = new NativeImage(PixelTile.SIZE, PixelTile.SIZE, false);
                DynamicTexture texture;
                try {
                    int[] cells = tile.decode();
                    for (int i = 0; i < cells.length; i++) image.setPixel(i % PixelTile.SIZE, i / PixelTile.SIZE, cells[i]);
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
            int side = coordinate.side();
            var a = transform.toScreen(new MapPoint(coordinate.x() * side, coordinate.y() * side));
            var b = transform.toScreen(new MapPoint((coordinate.x() + 1L) * side, (coordinate.y() + 1L) * side));
            List<UiRect> clips = paintMask == null ? null : paintMask.stream().filter(rect ->
                rect.left() < b.x() && rect.right() > a.x() && rect.top() < b.y() && rect.bottom() > a.y()
                    && rect.left() < scissor.right() && rect.right() > scissor.left()
                    && rect.top() < scissor.bottom() && rect.bottom() > scissor.top()).toList();
            cached.lease.retainFor(graphics.guiRenderState);
            graphics.guiRenderState.addGuiElement(new TextureState(cached.texture, a, b, clips, new Matrix3x2f(graphics.pose()), scissor, scissor));
        }
        if (!missing.isEmpty()) request(view, pixels, missing);
    }

    private View select(UiRect viewport, PixelLayer pixels, MapRasterPages.Window next) {
        var view = views.computeIfAbsent(viewport, ignored -> new View());
        if (views.size() > VIEW_ENTRIES) release(views.pollFirstEntry().getValue());
        if (view.pixels == pixels && next.equals(view.window)) return view;
        if (view.pixels != pixels) release(view);
        view.pixels = pixels;
        view.window = next;
        view.visible = next.nearestFirst();
        view.generation++;
        if (view.pending != null) view.pending.work().cancel();
        return view;
    }

    private void request(View view, PixelLayer pixels, List<MapRasterPages.Coordinate> coordinates) {
        var work = MapRenderWorker.shared.<List<Page>>submitCancellable(() -> {
            var loaded = new ArrayList<Page>(coordinates.size());
            for (var coordinate : coordinates) loaded.add(new Page(coordinate, MapRasterPages.read(pixels, coordinate)));
            return loaded;
        }, () -> {});
        if (work.admitted()) view.pending = new Read(view.generation, work);
    }

    private void acceptRead(View view) {
        if (view.pending == null || !view.pending.work().workerFinished().isDone()) return;
        var read = view.pending;
        view.pending = null;
        if (read.generation() != view.generation) return;
        try {
            for (var page : read.work().completion().join()) {
                var previous = pages.put(new PageKey(view, page.coordinate()), page);
                pageBytes += page.bytes() - (previous == null ? 0 : previous.bytes());
            }
            while (pageBytes > PAGE_BYTES || pages.size() > PAGE_ENTRIES) pageBytes -= pages.pollFirstEntry().getValue().bytes();
        } catch (CompletionException failure) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Unable to read cartography raster pages", failure);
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
        for (var view : views.values()) if (view.pending != null) view.pending.work().cancel();
        views.clear();
        pages.clear();
        pageBytes = 0;
    }

    void release(PixelLayer pixels) {
        var iterator = views.values().iterator();
        while (iterator.hasNext()) {
            var view = iterator.next();
            if (view.pixels == pixels) {
                release(view);
                iterator.remove();
            }
        }
    }

    private void release(View view) {
        if (view.pending != null) view.pending.work().cancel();
        if (view.pixels == null) return;

        var iterator = pages.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().view() == view) {
                pageBytes -= entry.getValue().bytes();
                iterator.remove();
            }
        }
    }

    int cachedTextures() { return textures.size(); }
    long estimatedBytes() { return (long) textures.size() * TILE_BYTES; }
    long[] statistics() { return new long[] {hits, misses, creations, evictions}; }

    public record TextureState(DynamicTexture texture, MapPoint a, MapPoint b, List<UiRect> clips, Matrix3x2fc pose,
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
