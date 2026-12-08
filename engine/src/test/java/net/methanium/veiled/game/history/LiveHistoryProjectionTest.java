package net.methanium.veiled.game.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.ExecutionProtectionPrevented;
import net.methanium.veiled.game.mechanics.schedule.ScheduledDeath;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

class LiveHistoryProjectionTest {
    @Test
    void factRangeMatchesReferenceAcrossSegmentBoundariesAndUnrelatedHistory() {
        var ledger = new MatchLedger();
        var context = new FactContext(0, MatchPhase.MEETING, 0);
        var victim = new UUID(0, 1);
        var source = new UUID(0, 2);
        var protection = new ExecutionProtectionPrevented(victim, source, "protection");
        for (int index = 0; index < 260; index++) {
            ledger.recordFact(context, protection);
            ledger.recordFact(context, new Unrelated(index));
        }

        for (long boundary : List.of(-1L, 0L, 1L, 2L, 509L, 510L, 511L, 512L, 519L, 520L, Long.MAX_VALUE)) {
            var expected = ledger.timeline().stream().filter(fact -> fact.id() > boundary
                && fact.value() instanceof ExecutionProtectionPrevented).toList();
            assertEquals(expected, ledger.factsAfter(ExecutionProtectionPrevented.class, boundary));
        }
        var empty = ledger.factsAfter(ExecutionProtectionPrevented.class, ledger.latestFactId());
        ledger.recordFact(context, protection);
        assertTrue(empty.isEmpty());
        assertEquals(1, ledger.factsAfter(ExecutionProtectionPrevented.class, 520).size());
    }

    @Test
    void canceledScheduledDeathStillSpendsForgetfulAfterRevival() {
        var session = TestSessionFactory.createConfiguredRoles("forgetful", "monk", "headsman");
        var player = session.players().getFirst();
        var victim = player.id();
        var request = new DeathRequest(victim, DeathCause.ABILITY, List.of(), true);
        assertFalse(session.ledger().hasScheduledDeathHistory(victim));
        assertTrue(session.deaths().resolve(List.of(request)).isEmpty());
        assertTrue(session.ledger().hasScheduledDeathHistory(victim));
        assertEquals(1, session.ledger().facts(ScheduledDeath.class).size());
        assertEquals(1, session.schedule().pending().size());

        assertEquals(1, session.deaths().resolve(List.of(request)).size());
        assertTrue(session.schedule().pending().isEmpty());
        player.revive();
        assertTrue(session.ledger().hasScheduledDeathHistory(victim));
        assertEquals(1, session.deaths().resolve(List.of(request)).size());
        assertEquals(1, session.ledger().facts(ScheduledDeath.class).size());
        assertFalse(player.alive());
    }

    private record Unrelated(int marker) implements HistoryFact {}
}
