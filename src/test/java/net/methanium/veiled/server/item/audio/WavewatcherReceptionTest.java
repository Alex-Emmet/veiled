package net.methanium.veiled.server.item.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class WavewatcherReceptionTest {
    private static final Vec3 FORWARD = new Vec3(0, 0, 1);

    @Test
    void nearerSignalsWinAtTheSameAimUntilTheRangeLimit() {
        assertEquals(1, power(0, 0));
        assertEquals(0.75, power(8, 0));
        assertEquals(0.5, power(16, 0));
        assertTrue(power(31.99, 0) > 0);
        assertEquals(0, power(32, 0));
        assertEquals(0, power(32.01, 0));
    }

    @Test
    void directionAndTurningCanDropAStationarySignal() {
        assertTrue(power(16, 29.99) > 0);
        assertEquals(0, power(16, 30.01));
        assertEquals(0, power(16, 180));
        assertEquals(0, MatchAudioDevices.signalPower(new Vec3(0, 0, 17), FORWARD, new Vec3(0, 0, 16)));
    }

    private static double power(double distance, double angle) {
        double radians = Math.toRadians(angle);
        return MatchAudioDevices.signalPower(Vec3.ZERO, FORWARD,
            new Vec3(distance * Math.sin(radians), 0, distance * Math.cos(radians)));
    }
}
