package net.methanium.veiled.game.knowledge.information.delivery;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

class KnowledgeDeliveryHistoryTest {
    @Test
    void spyReplacementKeepsPinnedRowsAndCommitsOneChange() {
        var knowledge = new PlayerKnowledge();
        var history = knowledge.history();
        var first = entry("spy_grimoire", 1);
        var other = entry("chef_info", 2);
        var replacement = entry("spy_grimoire", 3);
        assertEquals(0, history.revision());
        assertNull(history.nextRowAfter(0, 0));
        knowledge.add(first);
        knowledge.add(other);
        long pinned = history.revision();

        knowledge.add(replacement);
        var retired = history.nextRowAfter(0, pinned);
        assertEquals(first, retired.value());
        assertTrue(retired.visibleAt(pinned));
        assertFalse(retired.visibleAt(history.revision()));
        assertEquals(other, history.nextRowAfter(retired.id(), pinned).value());
        assertNull(history.nextRowAfter(pinned, pinned));
        assertEquals(List.of(other, replacement), knowledge.entries());

        var change = history.nextChangeAfter(pinned, history.revision());
        assertEquals(retired.id(), change.removedId());
        assertEquals(replacement, change.added());
        assertEquals(history.revision(), change.addedId());
    }

    @Test
    void endpointProjectionOmitsUnpublishedIntermediateSpyReadings() {
        var knowledge = new PlayerKnowledge();
        var history = knowledge.history();
        knowledge.add(entry("spy_grimoire", 1));
        long basis = history.revision();
        knowledge.add(entry("spy_grimoire", 2));
        var latest = entry("spy_grimoire", 3);
        knowledge.add(latest);
        long target = history.revision();

        var removal = history.nextEndpointChangeAfter(basis, basis, target);
        assertEquals(basis, removal.removedId());
        assertNull(removal.added());
        var addition = history.nextEndpointChangeAfter(basis, removal.revision(), target);
        assertNull(addition.removedId());
        assertEquals(latest, addition.added().value());
        assertNull(history.nextEndpointChangeAfter(basis, addition.revision(), target));
    }

    @Test
    void pruningSeparatesPlaybackRetentionFromCurrentKnowledgeAndDeduplication() {
        var knowledge = new PlayerKnowledge();
        var history = knowledge.history();
        var delivered = UUID.randomUUID();
        var replacement = entry("spy_grimoire", 2);
        knowledge.addOnce(delivered, entry("spy_grimoire", 1));
        knowledge.add(replacement);
        history.pruneRetiredThrough(history.revision());

        assertEquals(2, history.oldestBaselineRevision());
        assertThrows(IllegalArgumentException.class, () -> history.nextRowAfter(0, 1));
        assertEquals(replacement, history.nextRowAfter(0, 2).value());
        assertEquals(1, history.nextChangeAfter(0, 2).revision());

        history.pruneChangesThrough(history.revision());
        assertEquals(2, history.oldestChangeRevision());
        assertThrows(IllegalArgumentException.class, () -> history.nextChangeAfter(1, 2));
        assertNull(history.nextChangeAfter(2, 2));

        knowledge.addOnce(delivered, entry("spy_grimoire", 3));
        assertEquals(2, history.revision());
        assertEquals(List.of(replacement), knowledge.entries());
    }

    @Test
    void aPinnedScanBeyondTheOldWireCeilingKeepsItsOriginalEnd() {
        var knowledge = new PlayerKnowledge();
        var history = knowledge.history();
        for (int count = 0; count < 4_100; count++) knowledge.add(entry("chef_info", count));
        long pinned = history.revision();
        var expected = knowledge.entries();
        var actual = new ArrayList<KnowledgeEntry>();
        long cursor = 0;
        for (int count = 0; count < 20; count++) {
            var row = history.nextRowAfter(cursor, pinned);
            actual.add(row.value());
            cursor = row.id();
        }

        knowledge.add(entry("chef_info", 4_100));
        for (var row = history.nextRowAfter(cursor, pinned); row != null; row = history.nextRowAfter(cursor, pinned)) {
            actual.add(row.value());
            cursor = row.id();
        }
        assertEquals(expected, actual);
    }

    private static KnowledgeEntry entry(String source, int value) {
        return new KnowledgeEntry(ObservationType.COUNT_RESULT, InformationSubject.none(),
            InformationValue.integer(value), source, 0, MatchPhase.STARTING);
    }
}
