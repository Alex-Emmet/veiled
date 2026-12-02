package net.methanium.veiled.map.cartography;

import static net.methanium.veiled.map.fixtures.MapFixtures.largeCartography;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.cartography.model.MapPageWindow;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterDetailCompiler;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import org.junit.jupiter.api.Test;

class RasterTransformTest {
    private static final int INK = 0xFF294C60;
    private static final int OTHER = 0xFFFF6644;

    @Test
    void shiftedWindowAcrossTileEdgesCountsOnlyRetainedCells() {
        var source = PixelLayer.empty().paint(List.of(new PixelSpan(31, 31, 3, INK), new PixelSpan(0, 32, 1, OTHER)), 64, 64);
        var window = new MapPageWindow(-1, 30, 33, 34);
        var shifted = source.window(window);
        var expected = PixelLayer.empty().paint(List.of(new PixelSpan(32, 1, 2, INK), new PixelSpan(1, 2, 1, OTHER)), 34, 4);
        assertEquals(expected, shifted);
        assertEquals(new PixelLayer.PaintedCells(4, 3), source.countWindow(window));
    }

    @Test
    void nearestCellsFollowCeilBoundariesAcrossTheSourceTileSeam() {
        var source = PixelLayer.empty().paint(List.of(
            new PixelSpan(31, 31, 3, OTHER), new PixelSpan(31, 32, 3, INK), new PixelSpan(34, 32, 1, OTHER)), 64, 64);
        var resized = source.resize(52, 30, 1.5, .75);
        var expected = PixelLayer.empty().paint(List.of(new PixelSpan(47, 24, 4, INK), new PixelSpan(51, 24, 1, OTHER)), 52, 30);
        assertEquals(expected, resized);
        assertEquals(new PixelLayer.PaintedCells(7, 5), source.countResized(52, 30, 1.5, .75));
    }

    @Test
    void resizeAnalysisKeepsItsSpanBudgetAndCanBeInterrupted() {
        var source = largeCartography().pages().getFirst().drawing().pixels();
        assertThrows(IllegalArgumentException.class, () -> source.countResized(1024, 1024, 1, 1));
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () -> source.window(new MapPageWindow(0, 0, 8, 8)));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void sparseTransformsKeepCellsNearTheRepresentablePageLimit() {
        int side = CartographyLimits.PAGE_DIMENSION;
        int start = side - PixelTile.SIZE - 1;
        var source = PixelLayer.empty().paint(List.of(new PixelSpan(start, start, 3, INK)), side, side);
        assertEquals(source, source.resize(side, side, 1, 1));
        assertEquals(new PixelLayer.PaintedCells(3, 3), source.countResized(side, side, 1, 1));

        var window = new MapPageWindow(start, start, side, side);
        var expected = PixelLayer.empty().paint(List.of(new PixelSpan(0, 0, 3, INK)), window.width(), window.height());
        assertEquals(expected, source.window(window));
    }

    @Test
    void sparseCompiledDetailsAgreeWithIndividualReadsAtEveryLevel() throws Exception {
        int side = CartographyLimits.PAGE_DIMENSION;
        var dots = new ArrayList<PixelSpan>();
        for (int detail = 1; detail <= RasterPageAddress.MAX_DETAIL; detail++) {
            int stride = 1 << detail;
            int cell = side / stride * stride - stride / 2;
            dots.add(new PixelSpan(cell, cell, 1, INK));
        }
        var source = PixelLayer.empty().paint(dots, side, side);
        var levels = new java.util.HashSet<Integer>();
        RasterDetailCompiler.compile(source, side, side, RasterPageAddress.MAX_DETAIL, () -> {}, (detail, tile) -> {
            var address = new RasterPageAddress(tile.tileX(), tile.tileY(), detail);
            assertEquals(tile, address.read(source));
            assertTrue(levels.add(detail));
        });
        assertEquals(RasterPageAddress.MAX_DETAIL, levels.size());
    }
}
