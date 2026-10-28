package net.methanium.veiled.map.cartography;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EditorOperationHistoryTest {
    @Test void missingAcknowledgementRecoversCommittedOutcomeAndDuplicatesCannotReplaceIt() {
        var history = new EditorOperationHistory(); var id = UUID.randomUUID();
        var committed = history.complete(id, true, 7);
        assertSame(committed, history.recover(id, 12));
        assertSame(committed, history.complete(id, true, 13));
        assertSame(committed, history.complete(id, false, 14));
    }
    @Test void recoveringUnknownOperationPreventsDelayedExecution() {
        var history = new EditorOperationHistory(); var id = UUID.randomUUID();
        assertFalse(history.recover(id, 4).accepted());
        assertFalse(history.complete(id, true, 5).accepted());
    }
}
