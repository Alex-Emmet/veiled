package net.methanium.veiled.client.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class CameraFlashEffectTest {
    @Test
    void illuminatesShadowsButLeavesHighlightsUnchanged() {
        int shadow = 0x302820;
        int highlight = 0xE0D8C8;

        int illuminatedShadow = CameraFlashEffect.illuminate(shadow);

        assertTrue(luminance(illuminatedShadow) > luminance(shadow));
        assertEquals(highlight, CameraFlashEffect.illuminate(highlight));
    }

    @Test
    void appliesToTheCapturedPixelBuffer() {
        int[] pixels = {0x000000, 0xFFFFFF};

        CameraFlashEffect.illuminateInPlace(pixels);

        assertTrue(pixels[0] > 0);
        assertEquals(0xFFFFFF, pixels[1]);
    }

    private static int luminance(int rgb) {
        return (int) (((rgb >>> 16 & 255) * 0.2126) + ((rgb >>> 8 & 255) * 0.7152) + ((rgb & 255) * 0.0722));
    }
}
