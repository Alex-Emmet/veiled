package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class MapRasterCacheTest {
    @Test void zoomedViewportOnlyConstructsRunsForIntersectingTiles() {
        var tiles = new ArrayList<PixelTile>();
        int[] checkerboard = new int[1024];
        for (int i = 0; i < checkerboard.length; i++) checkerboard[i] = (i % 32 + i / 32) % 2 == 0 ? 0xFF000000 : 0xFFFFFFFF;
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) tiles.add(PixelTile.encode(x, y, checkerboard));
        var pixels = new PixelLayer(tiles); var cache = new MapRasterCache();
        var all = cache.visible(pixels, new MapPoint(0, 0), new MapPoint(512, 512));
        var visible = cache.visible(pixels, new MapPoint(64, 64), new MapPoint(95, 95));
        assertEquals(256 * 1024, all.size()); assertEquals(1024, visible.size());
        assertTrue(visible.stream().allMatch(span -> span.x() >= 64 && span.x() < 96 && span.y() >= 64 && span.y() < 96));
        var changed = pixels.paint(List.of(new PixelSpan(64, 64, 32, 0)), 512, 512);
        assertEquals(992, cache.visible(changed, new MapPoint(64, 64), new MapPoint(95, 95)).size());
        assertEquals(1024, cache.visible(changed, new MapPoint(0, 0), new MapPoint(31, 31)).size());
    }
    @Test void labelScaleStaysReadableWithoutMovingItsAnchor() {
        assertEquals(0.75, MapLabelLayout.screenScale(0.01));
        assertEquals(2, MapLabelLayout.screenScale(16));
        assertEquals(1, MapLabelLayout.canvasScale(1));
    }
}
