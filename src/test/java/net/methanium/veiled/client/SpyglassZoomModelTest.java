package net.methanium.veiled.client;

import net.methanium.veiled.client.photography.*;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpyglassZoomModelTest {
    @Test void fractionalScrollAccumulatesAndEachUseResets() {
        var zoom = new SpyglassZoomModel();
        zoom.scroll(.25); zoom.scroll(.5);
        assertEquals(1f, zoom.magnificationRelativeToVanilla());
        zoom.scroll(.25);
        assertEquals(1.125f, zoom.magnificationRelativeToVanilla());
        zoom.reset(); zoom.scroll(.5);
        assertEquals(1f, zoom.magnificationRelativeToVanilla());
    }
    @Test void largeAndInvalidInputCannotOverflowOrPoisonLaterScroll() {
        var zoom = new SpyglassZoomModel();
        zoom.scroll(Double.MAX_VALUE);
        assertEquals(1.5f, zoom.magnificationRelativeToVanilla());
        zoom.scroll(-1);
        assertEquals(1.375f, zoom.magnificationRelativeToVanilla());
        zoom.scroll(Double.NaN); zoom.scroll(Double.POSITIVE_INFINITY);
        assertEquals(1.375f, zoom.magnificationRelativeToVanilla());
        zoom.scroll(-Double.MAX_VALUE);
        assertEquals(.25f, zoom.magnificationRelativeToVanilla());
    }
}
