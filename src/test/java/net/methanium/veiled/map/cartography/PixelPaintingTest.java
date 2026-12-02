package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.raster.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import org.junit.jupiter.api.Test;

class PixelPaintingTest {
    @Test
    void fillsAtLargeCoordinatesWithoutMaterializingThePage() {
        int side = CartographyLimits.PAGE_DIMENSION;
        int cell = side - 1;
        var layer = PixelLayer.empty().paint(List.of(new PixelSpan(cell, cell, 1, 0xFF112233)), side, side);
        assertEquals(List.of(new PixelSpan(cell, cell, 1, 0)), PixelPainting.fill(layer, side, side, cell, cell, 0, 16, () -> false));
        assertThrows(IllegalArgumentException.class, () -> PixelPainting.line(0, 0, cell, cell, 0));
        assertThrows(IllegalArgumentException.class, () -> PixelPainting.rectangle(0, 0, 0, cell, 0, true));
    }

    @Test
    void largeCoordinateStrokesDeduplicateAndEmitOrderedSpans() {
        int side = CartographyLimits.PAGE_DIMENSION;
        int x = side - 3, y = side - 1;
        var left = new MapPoint(x, y);
        var right = new MapPoint(x + 2, y);
        var plain = new PixelStroke(side, side, 1, 0);
        plain.segment(right, left);
        plain.segment(left, right);
        assertEquals(3, plain.size());
        assertEquals(List.of(new PixelSpan(x, y, 3, 0)), plain.spans(1));

        var colored = new ColoredPixelStroke(side, side, 1);
        colored.segment(left, right, (column, row, along) -> column == x ? 0xFF112233 : 0xFF445566);
        colored.segment(right, left, (column, row, along) -> fail("Already colored cells are not sampled again"));
        assertEquals(List.of(new PixelSpan(x, y, 1, 0xFF112233), new PixelSpan(x + 1, y, 2, 0xFF445566)),
            colored.spans(2));
    }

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
