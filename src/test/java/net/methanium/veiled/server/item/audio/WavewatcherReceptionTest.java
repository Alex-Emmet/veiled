package net.methanium.veiled.server.item.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class WavewatcherReceptionTest {
    private static final Vec3 FORWARD = new Vec3(0, 0, 1);

    @Test
    void signalWeakensWithDistanceUntilTheRangeLimit() {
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

    @Test
    void distanceAngleAndDetuningEachReduceClarity() {
        assertEquals(100, clarity(0, 0, 885));
        assertEquals(75, clarity(8, 0, 885));
        assertEquals(50, clarity(16, 0, 885));
        assertTrue(clarity(16, 15, 885) < clarity(16, 0, 885));
        assertTrue(clarity(16, 15, 887) < clarity(16, 15, 885));
        assertEquals(0, clarity(16, 30.01, 885));
        assertEquals(0, clarity(32, 0, 885));
        assertEquals(0, clarity(8, 0, 891));
    }

    private static int clarity(double distance, double angle, int tuned) {
        return MatchAudioDevices.receptionClarity(Vec3.ZERO, FORWARD, target(distance, angle), tuned, 885);
    }

    private static double power(double distance, double angle) {
        return MatchAudioDevices.signalPower(Vec3.ZERO, FORWARD, target(distance, angle));
    }

    private static Vec3 target(double distance, double angle) {
        double radians = Math.toRadians(angle);
        return new Vec3(distance * Math.sin(radians), 0, distance * Math.cos(radians));
    }
}
