package net.methanium.veiled.game.history;

import static org.junit.jupiter.api.Assertions.*;

import net.methanium.veiled.game.MatchPhase;
import org.junit.jupiter.api.Test;

class MatchLedgerFactTest {
    @Test void snapshotsAndAssignableProjectionsRemainImmutableAcrossNestedCapture() {
        var ledger = new MatchLedger();
        var context = new FactContext(1, MatchPhase.MEETING, 2);
        ledger.recordFact(context, "first");
        var old = ledger.timeline();
        var typed = ledger.factValues(CharSequence.class);
        assertSame(old, ledger.timeline());
        assertSame(typed, ledger.factValues(CharSequence.class));
        try (var ignored = ledger.captureFacts(id -> {
            assertTrue(ledger.fact(id).isPresent());
            assertEquals(2, ledger.factValues(CharSequence.class).size());
        })) { ledger.causalFact(context, "second"); }
        assertEquals(1, old.size());
        assertEquals(java.util.List.of("first"), typed);
        assertEquals(java.util.List.of("first", "second"), ledger.factValues(CharSequence.class));
        assertTrue(ledger.fact(Long.MAX_VALUE).isEmpty());
    }

    @Test void genericRoleChangesAreIndexedWithoutChangingSpecializedCollection() {
        var ledger = new MatchLedger();
        var player = java.util.UUID.randomUUID();
        ledger.causalFact(new FactContext(2, MatchPhase.NIGHT_RESOLUTION, 1),
            new RoleChangeRecord(1, player, "imp", "monk"));
        assertEquals(1, ledger.roleChangesFor(player).size());
        assertTrue(ledger.roleChanges().isEmpty());
    }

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
