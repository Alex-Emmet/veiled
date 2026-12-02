package net.methanium.veiled.game.session;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.participant.admin.MatchClock;

class MatchClockTest {
    @Test void activationHoldAbsorbsLoadingTime() {
        var clock = new MatchClock();
        clock.initializeForActivation(100);
        assertFalse(clock.paused());
        assertEquals(100, clock.sample(10_000));
        clock.releaseActivation(10_000);
        assertEquals(101, clock.sample(10_001));
        assertThrows(IllegalStateException.class, () -> clock.releaseActivation(10_001));
    }

    @Test void activationHoldAndAdminPauseReleaseIndependently() {
        var clock = new MatchClock();
        clock.initializeForActivation(100);
        assertTrue(clock.pause(200));
        assertTrue(clock.resume(300));
        assertEquals(100, clock.sample(400));
        assertTrue(clock.pause(500));
        clock.releaseActivation(600);
        assertEquals(100, clock.sample(700));
        assertTrue(clock.paused());
        assertTrue(clock.resume(800));
        assertEquals(101, clock.sample(801));
    }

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
