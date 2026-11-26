package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.raster.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PixelPaintingTest {
    @Test void fillDoesNotReadAnUnrelatedIndexedTile() {
        var colors = new int[PixelTile.CELLS];
        colors[0] = 0xFF000000;
        var local = PixelTile.encode(0, 0, colors);
        var distant = PixelTile.encode(3, 3, colors);
        var tiles = new AbstractList<PixelTile>() {
            @Override public int size() { return 2; }
            @Override public PixelTile get(int index) {
                if (index == 0) return local;
                throw new AssertionError("Fill read an unrelated tile");
            }
        };
        var layer = PixelLayer.indexed(tiles, new int[] {0, 3 * 256 + 3}, local.encodedBytes() + distant.encodedBytes());
        assertEquals(List.of(new PixelSpan(0, 0, 1, 0xFF112233)), PixelPainting.fill(layer, 128, 128, 0, 0, 0xFF112233));
    }

    @Test void fillCrossesTileBoundariesButNotAColorBarrier() {
        var pixels = PixelLayer.empty().paint(List.of(new PixelSpan(0, 32, 64, 0xFF000000)), 64, 64);
        var spans = PixelPainting.fill(pixels, 64, 64, 0, 0, 0xFF112233);
        assertEquals(32, spans.size());
        assertTrue(spans.stream().allMatch(span -> span.length() == 64 && span.y() < 32));
    }
    @Test void fillHasABudgetAndCanBeCancelledDuringProcessing() {
        assertThrows(IllegalArgumentException.class, () -> PixelPainting.fill(PixelLayer.empty(), 512, 512, 0, 0,
            0xFF000000, 100, () -> false));
        var checks = new AtomicInteger();
        assertThrows(CancellationException.class, () -> PixelPainting.fill(PixelLayer.empty(), 512, 512, 0, 0,
            0xFF000000, 32_000_000, () -> checks.incrementAndGet() > 8));
        assertEquals(9, checks.get());
    }
}
