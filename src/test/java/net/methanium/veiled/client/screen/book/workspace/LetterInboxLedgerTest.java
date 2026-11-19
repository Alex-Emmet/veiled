package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class LetterInboxLedgerTest {
    private static Map<String, LetterInboxLedger.Input<String>> input(String text) {
        return Map.of("report", new LetterInboxLedger.Input<>(text, true, true));
    }
    @Test void baselineIsUnreadAndSilent() {
        var ledger = new LetterInboxLedger<String, String>();
        ledger.installBaseline(input("old"));
        var state = ledger.state("report");
        assertTrue(state.unread());
        assertTrue(ledger.drainReady(Map.of("report", state.revision())).isEmpty());
        assertThrows(IllegalStateException.class, () -> ledger.installBaseline(input("old")));
    }
    @Test void changedContentWaitsForItsOwnReadableRevisionAndDrainsOnce() {
        var ledger = new LetterInboxLedger<String, String>();
        ledger.installBaseline(input("old"));
        long old = ledger.state("report").revision();
        ledger.markRead("report", old);
        assertEquals(Set.of("report"), ledger.applyLive(input("new")).changed());
        long current = ledger.state("report").revision();
        assertTrue(current > old);
        ledger.markRead("report", old);
        assertTrue(ledger.state("report").unread());
        assertTrue(ledger.drainReady(Map.of("report", old)).isEmpty());
        assertTrue(ledger.drainReady(Map.of()).isEmpty());
        ledger.markRead("report", current);
        assertFalse(ledger.state("report").unread());
        assertEquals(List.of(new LetterInboxLedger.Version<>("report", current)), ledger.drainReady(Map.of("report", current)));
        assertTrue(ledger.drainReady(Map.of("report", current)).isEmpty());
        assertTrue(ledger.applyLive(input("new")).changed().isEmpty());
        assertEquals(current, ledger.state("report").revision());
    }
    @Test void pendingLiveContentSurvivesDelayedReferencesButNotRemovalOrReset() {
        var ledger = new LetterInboxLedger<String, String>();
        ledger.installBaseline(input("baseline"));
        ledger.applyLive(input("first"));
        long first = ledger.state("report").revision();
        ledger.applyLive(input("latest"));
        long latest = ledger.state("report").revision();
        assertTrue(ledger.drainReady(Map.of("report", first)).isEmpty());
        assertEquals(latest, ledger.drainReady(Map.of("report", latest)).getFirst().revision());
        ledger.applyLive(input("removed"));
        assertEquals(Set.of("report"), ledger.applyLive(Map.of()).removed());
        assertNull(ledger.state("report"));
        assertTrue(ledger.drainReady(Map.of("report", latest)).isEmpty());
        ledger.clear();
        ledger.installBaseline(input("restored"));
        assertTrue(ledger.drainReady(Map.of("report", ledger.state("report").revision())).isEmpty());
    }
    @Test void policyChangesNeverInventAnArrival() {
        var ledger = new LetterInboxLedger<String, String>();
        ledger.installBaseline(input("old"));
        ledger.applyLive(input("new"));
        long revision = ledger.state("report").revision();
        var silent = Map.of("report", new LetterInboxLedger.Input<>("new", false, false));
        assertTrue(ledger.applyLive(silent).changed().isEmpty());
        assertFalse(ledger.state("report").unread());
        assertEquals(revision, ledger.state("report").revision());
        ledger.applyLive(input("new"));
        assertTrue(ledger.drainReady(Map.of("report", revision)).isEmpty());
    }
}
