package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HotbarLayoutTest {
    @Test
    void diagramEndsAboveContextControls() {
        int height = 240;
        assertTrue(HotbarLayout.diagramBottom(height) < HotbarLayout.contextY(height));
        assertTrue(HotbarLayout.contextY(height) < HotbarLayout.abilityY(height));
        assertTrue(HotbarLayout.abilityY(height) < HotbarLayout.y(height));
    }

    @Test
    void actionBarIsCenteredForEqualWidthEntries() {
        int width = 320;
        int count = 4;
        int first = HotbarLayout.abilityX(width, count, 0);
        int last = HotbarLayout.abilityX(width, count, count - 1);
        double barCenter = (first + last + HotbarLayout.ABILITY_SIZE) / 2.0;
        assertEquals(width / 2.0, barCenter, 0.5);
    }
}
