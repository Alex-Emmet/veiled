package net.methanium.veiled.client.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CameraControllerTest {
    @Test
    void clampsZoomAndTracksExposureReservationLifecycle() {
        var controller = new CameraController(UUID.randomUUID(), UUID.randomUUID(), 35, 100, 50);
        controller.scroll(500);
        assertEquals(100, controller.focalLengthMm());

        controller.reserveExposure();
        assertTrue(controller.exposurePending());
        assertThrows(IllegalStateException.class, controller::reserveExposure);
        UUID exposureId = UUID.randomUUID();
        controller.exposureGranted(exposureId);
        controller.exposureFinished(UUID.randomUUID());
        assertTrue(controller.exposurePending());
        controller.exposureFinished(exposureId);
        assertFalse(controller.exposurePending());
    }
}
