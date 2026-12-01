package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.editing.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EditorOperationHistoryTest {
    @Test void expiredOutcomesStillRejectDelayedDuplicates() {
        var history = new EditorOperationHistory(); var first = UUID.randomUUID(); history.complete(first, true, 1);
        for (int i = 0; i < 10000; i++) history.complete(UUID.randomUUID(), true, i + 2);
        assertNotNull(history.get(first)); assertFalse(history.get(first).accepted());
        assertFalse(history.complete(first, true, 20000).accepted());
    }
    @Test void missingAcknowledgementRecoversCommittedOutcomeAndDuplicatesCannotReplaceIt() {
        var history = new EditorOperationHistory(); var id = UUID.randomUUID();
        var committed = history.complete(id, true, 7);
        assertSame(committed, history.recover(id, 12));
        assertSame(committed, history.complete(id, true, 13));
        assertSame(committed, history.complete(id, false, 14));
    }
    @Test void pendingOperationKeepsItsFingerprintAndCommittedReceipt() {
        var history = new EditorOperationHistory();
        var id = UUID.randomUUID();

        assertTrue(history.begin(id, "paint"));
        assertTrue(history.pending(id));
        assertTrue(history.matches(id, "paint"));
        assertFalse(history.matches(id, "erase"));
        assertFalse(history.begin(id, "erase"));

        var outcome = history.complete(id, true, 7, "paint");
        assertFalse(history.pending(id));
        assertTrue(history.matches(id, "paint"));
        assertFalse(history.matches(id, "erase"));
        assertSame(outcome, history.recover(id, 8));
    }

    @Test void recoveringUnknownOperationPreventsDelayedExecution() {
        var history = new EditorOperationHistory(); var id = UUID.randomUUID();
        assertFalse(history.recover(id, 4).accepted());
        assertFalse(history.complete(id, true, 5).accepted());
    }
}
