package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.workspace.CanvasSelectionTestAccess;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.Veiled;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class CartographyRenderPerformanceGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var spans = new ArrayList<PixelSpan>();
        for (int y = 0; y < 512; y++) for (int x = y % 2; x < 512; x += 2) spans.add(new PixelSpan(x, y, 1, 0xFF493426));
        var page = new MapPage("dense", "Dense drawing", 512, 512, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(PixelLayer.empty().paint(spans, 512, 512), List.of()), List.of(), List.of());
        CartographyValidator.requireValid(new CartographyDefinition("dense", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page)));
        var benchmark = context.computeOnClient(client -> new BenchmarkScreen(page));
        var previous = context.computeOnClient(client -> client.gui.screen());
        context.runOnClient(client -> {
            verifyTextSelection(client.font);
            benchmarkVertices(page);
        });
        try {
            context.runOnClient(client -> client.gui.setScreen(benchmark));
            context.waitFor(client -> benchmark.samples.size() >= 120);
            context.runOnClient(client -> {
                var sorted = benchmark.samples.stream().sorted().toList();
                var frames = benchmark.frameIntervals.stream().sorted().toList();
                Veiled.LOGGER.info("Dense cartography: tiles={}, cells={}, frames={}, extraction p50={} ms, extraction p95={} ms, frame interval p95={} ms",
                    page.drawing().pixels().tiles().size(), spans.size(), sorted.size(), sorted.get(sorted.size() / 2) / 1_000_000.0,
                    sorted.get(sorted.size() * 95 / 100) / 1_000_000.0, frames.get(frames.size() * 95 / 100) / 1_000_000.0);
                for (int mode = 0; mode < 2; mode++) {
                    var times = benchmark.modeFrames.get(mode).stream().sorted().toList();
                    Veiled.LOGGER.info("Cartography zoom {}: rendered frame interval p50={} ms, p95={} ms", mode == 0 ? 1 : 8,
                        times.get(times.size() / 2) / 1_000_000.0, times.get(times.size() * 95 / 100) / 1_000_000.0);
                }
            });
        } finally { context.runOnClient(client -> client.gui.setScreen(previous)); }
    }

    private static void verifyTextSelection(net.minecraft.client.gui.Font font) {
        for (double scale : new double[] {0.1, 1, 8}) for (String text : List.of("iiiiiiii", "WWWWWWWW")) {
            var label = new MapElement.Label("label", new MapPoint(10, 10), text, 0xFF000000);
            var page = new MapPage("base", "Base", 512, 512, new MapProjection(0, 0, 0, 0, 1, 1),
                new MapDrawing(PixelLayer.empty(), List.of(label)), List.of(), List.of());
            double right = 10 + font.width(text) * MapLabelLayout.canvasScale(scale);
            if (!"label".equals(CanvasSelectionTestAccess.selected(page, new MapPoint(right - 0.1, 10), scale))) throw new AssertionError("Visible label was not selectable");
            if (CanvasSelectionTestAccess.selected(page, new MapPoint(right + 0.1, 10), scale) != null) throw new AssertionError("Label selection exceeds rendered text");
        }
    }

    private static void benchmarkVertices(MapPage page) {
        var cache = new MapRasterCache();
        var bounds = new net.minecraft.client.gui.navigation.ScreenRectangle(0, 0, 512, 512);
        int fullBytes = 0;
        try (var buffer = new com.mojang.blaze3d.vertex.ByteBufferBuilder(8 * 1024 * 1024)) {
            for (int zoom : new int[] {1, 8}) {
                var samples = new ArrayList<Long>(); int bytes = 0;
                var transform = MapCanvasTransform.fit(512, 512, 0, 0, 512, 512).zoom(256, 256, zoom);
                var top = transform.toCanvas(0, 0); var bottom = transform.toCanvas(512, 512);
                for (int frame = 0; frame < 40; frame++) {
                    long started = System.nanoTime();
                    var runs = cache.visible(page.drawing().pixels(), top, bottom);
                    var state = new MapCanvasRenderer.RasterState(runs, transform, top, bottom, new org.joml.Matrix3x2f(), bounds, bounds);
                    var vertices = new com.mojang.blaze3d.vertex.BufferBuilder(buffer, com.mojang.renderpearl.api.pipeline.PrimitiveTopology.QUADS,
                        com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR);
                    state.buildVertices(vertices);
                    try (var mesh = vertices.buildOrThrow()) { bytes = mesh.vertexBuffer().remaining(); }
                    if (frame >= 10) samples.add(System.nanoTime() - started);
                    buffer.clear();
                }
                samples.sort(Long::compare);
                Veiled.LOGGER.info("Cartography zoom {}: vertex bytes={}, selection and vertex construction p50={} ms, p95={} ms", zoom, bytes,
                    samples.get(samples.size() / 2) / 1_000_000.0, samples.get(samples.size() * 95 / 100) / 1_000_000.0);
                if (zoom == 1) fullBytes = bytes;
                else if (bytes >= fullBytes / 16) throw new AssertionError("Zoomed rendering constructed offscreen geometry");
            }
        }
    }

    private static final class BenchmarkScreen extends Screen {
        private final MapPage page;
        private final List<Long> samples = new ArrayList<>();
        private final List<Long> frameIntervals = new ArrayList<>();
        private final List<List<Long>> modeFrames = List.of(new ArrayList<>(), new ArrayList<>());
        private long previousFrame;
        private int frames;

        BenchmarkScreen(MapPage page) { super(Component.literal("Cartography render benchmark")); this.page = page; }

        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            MapCanvasRenderer.beginFrame();
            long frameStarted = System.nanoTime();
            int mode = frames < 90 ? 0 : 1;
            boolean sample = frames >= 30 && (mode == 0 || frames >= 120);
            if (sample && previousFrame != 0) {
                frameIntervals.add(frameStarted - previousFrame);
                modeFrames.get(mode).add(frameStarted - previousFrame);
            }
            previousFrame = frameStarted;
            var viewport = new UiRect(0, 0, width, height);
            var fit = MapCanvasTransform.fit(512, 512, 0, 0, width, height);
            // Compare full-page and zoomed render work after warming each viewport.
            double phase = frames * 0.07;
            var transform = fit.zoom(width / 2.0, height / 2.0, mode == 0 ? 1 : 8)
                .pan(mode == 0 ? 0 : Math.sin(phase) * width * 0.2, mode == 0 ? 0 : Math.cos(phase) * height * 0.2);
            long started = System.nanoTime();
            MapCanvasRenderer.render(graphics, page, transform, new MapRenderOptions(false, null, null, List.of(), null), viewport);
            long elapsed = System.nanoTime() - started;
            if (sample) samples.add(elapsed);
            frames++;
        }
    }
}
