package net.methanium.veiled.client.locator;

import static org.junit.jupiter.api.Assertions.*;
import net.methanium.veiled.config.model.LocatorBarMode;
import org.junit.jupiter.api.Test;

class LocatorMarkerScaleTest {
    @Test void markersShrinkMonotonicallyAcrossEachMap() {
        for (var mode : new LocatorBarMode[] { LocatorBarMode.DOTS, LocatorBarMode.HEADS }) {
            int previous = Integer.MAX_VALUE;
            for (int distance = 0; distance <= 400; distance++) {
                int size = LocatorMarkerScale.size(distance, 200, mode);
                assertTrue(size <= previous);
                previous = size;
                assertEquals(size, LocatorMarkerScale.size(distance * 3, 600, mode));
            }
            assertTrue(LocatorMarkerScale.size(0, 200, mode) > LocatorMarkerScale.size(200, 200, mode));
        }
        assertEquals(11, LocatorMarkerScale.size(0, 200, LocatorBarMode.DOTS));
        assertEquals(3, LocatorMarkerScale.size(200, 200, LocatorBarMode.DOTS));
        assertEquals(15, LocatorMarkerScale.size(0, 200, LocatorBarMode.HEADS));
        assertEquals(8, LocatorMarkerScale.size(200, 200, LocatorBarMode.HEADS));
        assertEquals(0, LocatorMarkerScale.size(0, 200, LocatorBarMode.OFF));
    }
}
