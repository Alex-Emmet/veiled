package net.methanium.veiled.client.screen.cartography.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import org.junit.jupiter.api.Test;

final class MapRasterPagesTest {
    @Test
    void fractionalZoomReadsNativeTilesAcrossTheViewportBoundary() {
        var pixels = PixelLayer.empty().paint(List.of(new PixelSpan(31, 16, 2, 0xFF009933)), 64, 32);
        var window = MapRasterPages.window(new MapPoint(30.9, 10), new MapPoint(32.1, 20), 0.75);

        assertEquals(0, window.detail());
        assertEquals(2, window.size());
        for (var coordinate : window.nearestFirst())
            assertSame(pixels.tile(coordinate.x(), coordinate.y()), MapRasterPages.read(pixels, coordinate));
    }

    @Test
    void detailSamplesTheCorrectSourceTilesOnEitherSideOfPageBoundary() {
        int forest = 0xFF009933, water = 0xFF003399;
        var pixels = PixelLayer.empty().paint(List.of(
            new PixelSpan(126, 2, 1, forest),
            new PixelSpan(130, 2, 1, water),
            new PixelSpan(126, 126, 1, water)
        ), 256, 128);
        var left = MapRasterPages.read(pixels, new MapRasterPages.Coordinate(0, 0, 2)).decode();
        var right = MapRasterPages.read(pixels, new MapRasterPages.Coordinate(1, 0, 2)).decode();

        assertEquals(forest, left[31]);
        assertEquals(water, right[0]);
        assertEquals(water, left[PixelTile.CELLS - 1]);
        assertEquals(0, right[1]);
    }

    @Test
    void fullPageReadsUseBoundedDetailAndStartNearestTheCenter() {
        var window = MapRasterPages.window(new MapPoint(0, 0), new MapPoint(8192, 8192), 0.05);

        assertTrue(window.size() <= MapRasterPages.MAX_VISIBLE_PAGES);
        assertTrue(window.detail() > 0);
        var first = window.nearestFirst().getFirst();
        assertEquals(window.centerX(), first.x());
        assertEquals(window.centerY(), first.y());
    }
}
