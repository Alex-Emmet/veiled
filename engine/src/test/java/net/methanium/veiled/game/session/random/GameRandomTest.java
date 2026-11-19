package net.methanium.veiled.game.session.random;

import net.methanium.veiled.game.session.random.GameRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GameRandomTest {
    @Test
    void randomInclusiveRangeStaysInsideBounds() {
        GameRandom random = new GameRandom(12345L);

        for (int i = 0; i < 1000; i++) {
            int value = random.betweenInclusive(20, 40);
            assertTrue(value >= 20);
            assertTrue(value <= 40);
        }
    }

    @Test
    void randomInclusiveRangeAllowsSingleValue() {
        assertEquals(20, new GameRandom(12345L).betweenInclusive(20, 20));
    }

    @Test
    void randomInclusiveRangeRejectsReversedBounds() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new GameRandom(12345L).betweenInclusive(40, 20)
        );
    }
}
