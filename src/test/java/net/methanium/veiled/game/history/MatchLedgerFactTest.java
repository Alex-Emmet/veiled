package net.methanium.veiled.game.history;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.role.RoleChangeRecord;

import static org.junit.jupiter.api.Assertions.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

class MatchLedgerFactTest {
    private interface TestValue extends HistoryFact {}
    private record TestFact(String value) implements TestValue {}
    @Test void snapshotsAndAssignableProjectionsRemainImmutableAcrossNestedCapture() {
        var ledger = new MatchLedger();
        var context = new FactContext(1, MatchPhase.MEETING, 2);
        ledger.recordFact(context, new TestFact("first"));
        var old = ledger.timeline();
        var typed = ledger.factValues(TestValue.class);
        assertSame(old, ledger.timeline());
        assertSame(typed, ledger.factValues(TestValue.class));
        try (var ignored = ledger.captureFacts(id -> {
            assertTrue(ledger.fact(id).isPresent());
            assertEquals(2, ledger.factValues(TestValue.class).size());
        })) { ledger.causalFact(context, new TestFact("second")); }
        assertEquals(1, old.size());
        assertEquals(java.util.List.of(new TestFact("first")), typed);
        assertEquals(java.util.List.of(new TestFact("first"), new TestFact("second")), ledger.factValues(TestValue.class));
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
        var first = ledger.recordFact(context, new TestFact("first"));
        ledger.causalFact(context, new TestFact("second"));
        assertEquals(first, ledger.timeline().getFirst());
        assertEquals(first.id() + 1, ledger.latestFactId());
    }
}
