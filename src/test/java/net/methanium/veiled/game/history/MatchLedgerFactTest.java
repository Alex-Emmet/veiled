package net.methanium.veiled.game.history;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.methanium.veiled.game.MatchPhase;
import org.junit.jupiter.api.Test;

class MatchLedgerFactTest {
    @Test
    void returningFactHasSameStableIdAsTimeline() {
        var ledger = new MatchLedger();
        var context = new FactContext(1, MatchPhase.MEETING, 2);
        var first = ledger.recordFact(context, "first");
        ledger.causalFact(context, "second");
        assertEquals(first, ledger.timeline().getFirst());
        assertEquals(first.id() + 1, ledger.latestFactId());
    }
}
