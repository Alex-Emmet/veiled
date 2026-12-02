package net.methanium.veiled.client.voice.geometry;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceSceneCaptureTest {
    @Test void boundsIncludeBothEndpointsAndExpandPaddingWithinTheConfiguredCap() {
        var compact = new VoiceSceneCapture(new Vec3(10.2, 20.2, -5.2), new Vec3(20.2, 25.2, 7.2), 2, 32);
        var expanded = new VoiceSceneCapture(new Vec3(10.2, 20.2, -5.2), new Vec3(20.2, 25.2, 7.2), 8, 32);

        assertTrue(compact.contains(BlockPos.containing(10.2, 20.2, -5.2)));
        assertTrue(compact.contains(BlockPos.containing(20.2, 25.2, 7.2)));
        assertTrue(expanded.width() > compact.width());
        assertTrue(expanded.height() > compact.height());
        assertTrue(expanded.depth() > compact.depth());
        assertTrue(expanded.width() <= 32);
        assertTrue(expanded.height() <= 32);
        assertTrue(expanded.depth() <= 32);
    }

    @Test void cappedBoundsStillContainEndpointsWhenTheirExtentFits() {
        var capture = new VoiceSceneCapture(new Vec3(-20.2, 3.2, 14.2), new Vec3(30.2, 3.2, 14.2), 8, 64);
        assertTrue(capture.contains(BlockPos.containing(-20.2, 3.2, 14.2)));
        assertTrue(capture.contains(BlockPos.containing(30.2, 3.2, 14.2)));
        assertEquals(64, capture.width());
    }
}
