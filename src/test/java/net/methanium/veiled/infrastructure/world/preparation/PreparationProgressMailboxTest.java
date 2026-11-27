package net.methanium.veiled.infrastructure.world.preparation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class PreparationProgressMailboxTest {
    @Test void coalescesReportsAndRejectsEarlierStages() {
        var mailbox = new PreparationProgressMailbox();
        for (int completed = 1; completed <= 100; completed++) {
            mailbox.report(new MatchPreparationProgress(MatchPreparationStage.CREATING_RUNTIME, completed, 0, "copy"));
        }
        assertEquals(100, mailbox.drain().completed());
        assertNull(mailbox.drain());
        mailbox.report(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_CHUNKS));
        mailbox.report(MatchPreparationProgress.stage(MatchPreparationStage.CREATING_RUNTIME));
        assertEquals(MatchPreparationStage.LOADING_CHUNKS, mailbox.drain().stage());
        assertNull(new PreparationProgressMailbox().drain());
    }
}
