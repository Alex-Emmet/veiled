package net.methanium.veiled.client.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class CameraProjectionTest {
    @Test
    void viewportFrameAndOutputCropUseTheSameCenteredAspect() {
        var frame = CameraProjection.centeredFrame(2560, 1080, 640, 360);
        var crop = CameraProjection.centeredCrop(2560, 1080, 640, 360);

        assertEquals(1920, frame.width());
        assertEquals(1080, frame.height());
        assertEquals(frame.x(), crop.x());
        assertEquals(frame.y(), crop.y());
        assertEquals(frame.width(), crop.width());
        assertEquals(frame.height(), crop.height());
    }

    @Test
    void longerFocalLengthNarrowsTheViewfinder() {
        float wide = CameraProjection.focalFov(70, 28);
        float telephoto = CameraProjection.focalFov(70, 100);

        assertTrue(telephoto < wide);
        assertEquals(70, wide, 0.001);
    }
}
