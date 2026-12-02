package net.methanium.veiled.map.cartography;

import static net.methanium.veiled.map.fixtures.MapFixtures.largeCartography;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.cartography.model.MapPageWindow;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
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
}
