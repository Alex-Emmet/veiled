package net.methanium.veiled.client.recap;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecapTooltipViewportTest {
    @Test void boundsEmptyTinyAndLargeViewportsWithoutOverflow() {
        for (int width : new int[] {0, 1, 8, 320, 1920}) for (int height : new int[] {0, 1, 8, 240, 1080}) {
            var frame = RecapTooltipViewport.fit(width, height, 260, Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE);
            assertTrue(frame.x() >= 0 && frame.y() >= 0);
            assertTrue((long) frame.x() + frame.width() <= width);
            assertTrue((long) frame.y() + frame.height() <= height);
        }
        assertEquals(Long.MAX_VALUE - 100, RecapTooltipViewport.clampScroll(Long.MAX_VALUE, Long.MAX_VALUE, 100));
        assertEquals(0, RecapTooltipViewport.clampScroll(-1, 100, 20));
        assertEquals(0, RecapTooltipViewport.clampScroll(100, 10, 20));
    }
}
