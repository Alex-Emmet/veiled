package net.methanium.veiled.client.photography;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class CameraFramePreparerTest {
    @Test
    void rejectsSourceDimensionsThatOverflowTheReadbackByteIndex() {
        assertNull(CameraFramePreparer.tryReserve(32_768, 32_768, 4));
        assertNull(CameraFramePreparer.tryReserve(640, 360, 0));
    }

    @Test
    void reservesDetachedOutputSeparatelyFromReadback() {
        try (var readback = CameraFramePreparer.tryReserve(640, 360, 4);
                var output = CameraFramePreparer.tryReserveOutput()) {
            assertNotNull(readback);
            assertNotNull(output);
        }
    }
}
