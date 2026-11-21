package net.methanium.veiled.game.knowledge.information.delivery;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.session.state.MatchPhase;

class KnowledgeDeliveryHistoryLeaseTest {
    @Test
    void pausedReaderKeepsReplacedSpyEntryUntilTheLastLeaseCloses() {
        var history = new KnowledgeDeliveryHistory();
        history.add(entry("spy_grimoire", "first"));
        history.add(entry("snitch_safe_claims", "claims"));
        var first = history.retainBaseline();
        var second = history.retainBaseline();
        history.add(entry("spy_grimoire", "second"));

        history.pruneRetiredThrough(history.revision());
        assertEquals(List.of("first", "claims"), read(first));

        first.close();
        first.close();
        history.pruneRetiredThrough(history.revision());
        assertEquals(List.of("first", "claims"), read(second));

        second.close();
        history.pruneRetiredThrough(history.revision());
        assertEquals(history.revision(), history.oldestBaselineRevision());
        var stored = new ArrayList<String>();
        for (var row = history.nextRowAfter(0, history.revision()); row != null; row = history.nextRowAfter(row.id(), history.revision()))
            stored.add(row.value().value().textValue());
        assertEquals(List.of("claims", "second"), stored);
        assertThrows(IllegalStateException.class, () -> second.nextRowAfter(0));
    }

    private static List<String> read(KnowledgeDeliveryHistory.ReadLease lease) {
        var values = new ArrayList<String>();
        long cursor = 0;
        for (var row = lease.nextRowAfter(cursor); row != null; row = lease.nextRowAfter(cursor)) {
            cursor = row.id();
            if (row.visibleAt(lease.revision())) values.add(row.value().value().textValue());
        }
        return values;
    }

    private static KnowledgeEntry entry(String source, String text) {
        return new KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.text(text),
            source, 0, MatchPhase.STARTING);
    }
}
