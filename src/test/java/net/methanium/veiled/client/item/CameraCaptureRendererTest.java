package net.methanium.veiled.client.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CameraCaptureRendererTest {
    @Test
    void longerFocalLengthNarrowsBothFieldsOfView() {
        double wide = CameraCaptureRenderer.horizontalFovDegrees(28);
        double telephoto = CameraCaptureRenderer.horizontalFovDegrees(50);
        double vertical = CameraCaptureRenderer.verticalFovDegrees(50, 640, 360);

        assertTrue(wide > telephoto);
        assertTrue(telephoto > vertical);
        assertEquals(2.0 * Math.toDegrees(Math.atan(36.0 / 100.0)), telephoto, 1e-9);
    }

    @Test
    void invalidOpticsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> CameraCaptureRenderer.horizontalFovDegrees(0));
        assertThrows(IllegalArgumentException.class, () -> CameraCaptureRenderer.verticalFovDegrees(35, 0, 360));
    }
}
