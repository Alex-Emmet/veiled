package net.methanium.veiled.client.recap.ending;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MatchEndReadProgressTest {
    @Test
    void continuousRenderingCanEarnCreditAcrossSparseSamples() {
        var progress = new MatchEndReadProgress();
        for (int frame = 0; frame < 20; frame++) progress.render(10, frame * 50_000_000L);

        assertFalse(progress.complete(29, 10, 30, 1_000_000_000L));
        assertTrue(progress.complete(30, 10, 30, 1_000_000_000L));
    }

    @Test
    void focusLossAndResumeDoNotCreditUnseenPlayback() {
        var progress = new MatchEndReadProgress();
        progress.render(10, 0);
        assertFalse(progress.complete(30, 10, 30, 50_000_000L));
        progress.reset();

        for (int frame = 0; frame < 20; frame++) progress.render(15, frame * 50_000_000L);
        assertFalse(progress.complete(30, 10, 30, 1_000_000_000L));
        assertFalse(progress.complete(30, 10, 30, 2_000_000_000L));
    }
}
