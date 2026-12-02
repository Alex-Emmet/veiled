package net.methanium.veiled.game.session.random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.Random;
import org.junit.jupiter.api.Test;

class GameRandomTest {
    @Test
    void reservationsPreserveTheJavaRandomSequenceAndReleaseOnCancellation() {
        var expected = new Random(-51L);
        var actual = new GameRandom(-51L);
        for (int bound : new int[] {1, 17, 1_073_741_825, Integer.MAX_VALUE}) {
            int index = expected.nextInt(bound);
            try (var cancelled = actual.reserveIndex(BigInteger.valueOf(bound))) {
                assertEquals(BigInteger.valueOf(index), cancelled.index());
                assertThrows(IllegalStateException.class, actual::nextLong);
            }
            try (var committed = actual.reserveIndex(BigInteger.valueOf(bound))) {
                assertEquals(BigInteger.valueOf(index), committed.index());
                committed.commit();
            }
            assertEquals(expected.nextLong(), actual.nextLong());
        }
    }

    @Test
    void largeReservationReplaysVersionOneRejectionDraws() {
        var expected = new Random(56);
        var actual = new GameRandom(56);
        var bound = BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(19));
        var bytes = new byte[9];
        BigInteger index;
        do {
            expected.nextBytes(bytes);
            bytes[0] &= 1;
            index = new BigInteger(1, bytes);
        } while (index.compareTo(bound) >= 0);

        try (var reservation = actual.reserveIndex(bound)) {
            assertEquals(index, reservation.index());
            reservation.commit();
        }
        assertEquals(expected.nextLong(), actual.nextLong());
    }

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
