package net.methanium.veiled.game.session;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.participant.admin.MatchClock;

class MatchClockTest {
    @Test void pauseAndResumeAreIdempotentAndDoNotAccumulateOffsets() {
        var clock = new MatchClock();
        clock.initialize(100);
        assertTrue(clock.pause(110));
        assertFalse(clock.pause(200));
        assertEquals(110, clock.sample(10000));
        assertTrue(clock.resume(10000));
        assertFalse(clock.resume(10010));
        assertEquals(120, clock.now());
        assertEquals(130, clock.sample(10020));
        assertThrows(IllegalArgumentException.class, () -> clock.sample(10019));
    }
}
