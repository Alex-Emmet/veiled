package net.methanium.veiled.game.mechanics.meeting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class EarlyEndThresholdsTest {
    @Test
    void requiresCeilingOfTwoThirds() {
        int[] expected = {
            0,
            1, 2, 2,
            3, 4, 4,
            5, 6, 6,
            7, 8, 8,
            9, 10, 10
        };

        for (int eligible = 0; eligible < expected.length; eligible++) {
            assertEquals(expected[eligible], EarlyEndThresholds.requiredApprovals(eligible),
                "eligible=" + eligible);
        }
    }

    @Test
    void rejectsNegativeElectorateSize() {
        assertThrows(IllegalArgumentException.class, () -> EarlyEndThresholds.requiredApprovals(-1));
    }
}
