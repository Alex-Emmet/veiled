package net.methanium.veiled.game.session.random;

import net.methanium.veiled.game.session.random.TickMath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TickMathTest {
    @Test void saturatesAtLongMaxValue() {
        assertEquals(Long.MAX_VALUE, TickMath.deadline(Long.MAX_VALUE - 2, 3));
        assertEquals(12, TickMath.deadline(10, 2));
    }
    @Test void rejectsNegativeDurations() {
        assertThrows(IllegalArgumentException.class, () -> TickMath.deadline(0, -1));
    }
}
