package net.methanium.veiled.client.voice;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceDirectionalityTest {
    private final VoiceDirectionSettings settings = new VoiceDirectionSettings(0.5, 1, 0.8, 1);

    @Test void speakerFacingOpeningIsLouderEvenWhenListenerIsBehindSpeaker() {
        Vec3 source = Vec3.ZERO, opening = new Vec3(5, 0, 0), listener = new Vec3(-2, 0, 4);
        double facing = VoiceDirectionality.combinedGain(source, new Vec3(1, 0, 0), listener,
            opening.subtract(listener), opening, opening, settings);
        double away = VoiceDirectionality.combinedGain(source, new Vec3(-1, 0, 0), listener,
            opening.subtract(listener), opening, opening, settings);
        assertEquals(1, facing, 1.0e-9);
        assertEquals(0.5, away, 1.0e-9);
    }

    @Test void listenerAttentionUsesDoorwayRatherThanPhysicalSpeaker() {
        Vec3 source = new Vec3(-5, 0, 0), opening = new Vec3(0, 0, 5), listener = Vec3.ZERO;
        double toward = VoiceDirectionality.combinedGain(source, opening.subtract(source), listener,
            opening, opening, opening, settings);
        double away = VoiceDirectionality.combinedGain(source, opening.subtract(source), listener,
            opening.scale(-1), opening, opening, settings);
        assertEquals(1, toward, 1.0e-9);
        assertEquals(0.8, away, 1.0e-9);
    }

    @Test void degenerateDirectionsAreNeutralAndGainsAreValidated() {
        assertEquals(1, VoiceDirectionality.alignment(Vec3.ZERO, new Vec3(1, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> new VoiceDirectionSettings(Double.NaN, 1, 0.8, 1));
        assertThrows(IllegalArgumentException.class, () -> new VoiceDirectionSettings(2, 1, 0.8, 1));
    }

    @Test void totalPathDistanceAndPolicyComposeOnce() {
        double distance = VoiceDistanceAttenuation.linearClamped(25, 10, 30);
        assertEquals(0.25, distance);
        assertEquals(0.2, VoiceDistanceAttenuation.compose(0.8, 2, distance * 0.5, 4), 1.0e-9);
        assertEquals(0, VoiceDistanceAttenuation.compose(1, 0, 1, 4));
        assertEquals(4, VoiceDistanceAttenuation.compose(1, 100, 1, 4));
        assertEquals(0, VoiceDistanceAttenuation.linearClamped(31, 10, 30));
        assertEquals(1, VoiceDistanceAttenuation.linearClamped(5, 10, 30));
        assertEquals(1, VoiceDistanceAttenuation.linearClamped(5, 10, 10));
    }

    @Test void smoothingIsTimeBasedAndMonotone() {
        double once = VoiceDistanceAttenuation.smooth(0, 1, 0.1, 0.12);
        double twice = VoiceDistanceAttenuation.smooth(VoiceDistanceAttenuation.smooth(0, 1, 0.05, 0.12), 1, 0.05, 0.12);
        assertEquals(once, twice, 1.0e-9);
        assertTrue(once > 0 && once < 1);
    }
}
