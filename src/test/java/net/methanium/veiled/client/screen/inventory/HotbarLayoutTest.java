package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;


import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class HotbarLayoutTest {
    @Test
    void chromeStartsOnePixelAboveHotbarTexture() {
        int height = 240;
        assertEquals(HotbarLayout.y(height) - 1, HotbarLayout.chromeTop(height));
    }
}
