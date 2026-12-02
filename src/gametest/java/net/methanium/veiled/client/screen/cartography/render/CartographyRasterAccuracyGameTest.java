package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class CartographyRasterAccuracyGameTest implements FabricClientGameTest {
    private static final int RED = 0xFFCC2244, BLUE = 0xFF22AACC;
    private static final int ERASE_TOP = 30, ERASE_HEIGHT = 4;
    private static final List<PixelSpan> ERASE = java.util.stream.IntStream.range(ERASE_TOP, ERASE_TOP + ERASE_HEIGHT)
        .mapToObj(y -> new PixelSpan(16, y, 32, 0)).toList();

    @Override public void runTest(ClientGameTestContext context) {
        var pixels = new ArrayList<PixelSpan>();
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) pixels.add(new PixelSpan(x, y, 1, (x + y) % 2 == 0 ? RED : BLUE));
        var page = new MapPage("accuracy", "Accuracy", 64, 64, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(PixelLayer.empty().paint(pixels, 64, 64), List.of()), List.of(), List.of());
        var document = new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        var paged = CartographyCodec.decode(CartographyCodec.encode(document)).pages().getFirst();
        if (paged.drawing().pixels().resident()) throw new AssertionError("Viewport fixture did not use file-backed tiles");

        var previous = context.computeOnClient(client -> client.gui.screen());
        int guiScale = context.computeOnClient(client -> client.options.guiScale().get());
        try {
            context.runOnClient(client -> { client.options.guiScale().set(1); client.resizeGui(); });
            for (double scale : new double[] {0.25, 0.75, 1, 1.25, 4.1, 8}) for (boolean erase : new boolean[] {false, true}) {
                var screen = context.computeOnClient(client -> new RasterScreen(paged, scale, erase));
                context.runOnClient(client -> client.gui.setScreen(screen)); context.waitTicks(4);
                var path = context.takeScreenshot("cartography-raster-" + scale + (erase ? "-erase" : ""));
                try {
                    var image = ImageIO.read(path.toFile());
                    double sx = image.getWidth() / (double) screen.width, sy = image.getHeight() / (double) screen.height;
                    int right = Math.min(image.getWidth() - 1, (int) ((32.31 + 64 * scale) * sx) + 1);
                    int bottom = Math.min(image.getHeight() - 1, (int) ((32.73 + 64 * scale) * sy) + 1);
                    for (int y = (int) (30 * sy); y <= bottom; y++) for (int x = (int) (30 * sx); x <= right; x++) {
                        double gx = (x + 0.5) / sx, gy = (y + 0.5) / sy;
                        int cx = (int) Math.floor((gx - 32.31) / scale), cy = (int) Math.floor((gy - 32.73) / scale);
                        boolean onPage = cx >= 0 && cx < 64 && cy >= 0 && cy < 64;
                        int sampleX = scale < 0.5 ? cx / 2 * 2 + 1 : cx;
                        int sampleY = scale < 0.5 ? cy / 2 * 2 + 1 : cy;
                        boolean painted = onPage && !(erase && sampleY >= ERASE_TOP && sampleY < ERASE_TOP + ERASE_HEIGHT
                            && sampleX >= 16 && sampleX < 48);
                        int expected = painted ? (sampleX + sampleY) % 2 == 0 ? RED : BLUE : background((int) gy);
                        if (image.getRGB(x, y) != expected) throw new AssertionError("Raster differs at " + x + "," + y + " scale=" + scale
                            + " erase=" + erase + " expected=" + Integer.toHexString(expected) + " actual=" + Integer.toHexString(image.getRGB(x, y)));
                    }
                } catch (java.io.IOException failure) { throw new AssertionError(failure); }
            }
        } finally { context.runOnClient(client -> { client.options.guiScale().set(guiScale); client.resizeGui(); client.gui.setScreen(previous); }); }
    }
    private static int background(int y) { return y / 8 % 2 == 0 ? 0xFFFCFCF2 : 0xFFBBAA88; }
    private static final class RasterScreen extends Screen {
        private final MapPage page;
        private final double scale;
        private final boolean erase;
        RasterScreen(MapPage page, double scale, boolean erase) { super(Component.literal("Raster accuracy")); this.page = page; this.scale = scale; this.erase = erase; }
        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            MapCanvasRenderer.beginFrame();
            for (int y = 0; y < height; y += 8) graphics.fill(0, y, width, Math.min(height, y + 8), background(y));
            graphics.nextStratum();
            MapCanvasRenderer.render(graphics, page, new MapCanvasTransform(32.31, 32.73, scale, 0, 0),
                new MapRenderOptions(false, false, null, null, List.of(), null, erase ? ERASE : List.of()), new UiRect(0, 0, width, height));
        }
    }
}
