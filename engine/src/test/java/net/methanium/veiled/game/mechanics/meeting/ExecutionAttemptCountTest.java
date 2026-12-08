package net.methanium.veiled.game.mechanics.meeting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.methanium.veiled.game.content.ContentRuleContributions;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
import net.methanium.veiled.game.mechanics.action.mutation.ActionMutationPolicy;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class ExecutionAttemptCountTest {
    @Test void scapegoatPreservesTheOriginWithoutCountingASecondAttempt() {
        assertSubstitution(ExpandedRoleTestSupport.session("scapegoat", "fool", "monk", "imp", "soldier"));
    }

    @Test void contributedSubstitutionReceivesTheCommittedReceipt() {
        var core = TestSessionFactory.initializeCoreContent();
        var rules = new ContentRuleContributions(Map.of(), List.of(), session -> ActionCommitmentScope.NONE,
            ActionMutationPolicy.NONE, Map.of(), Map.of(), Map.of("monk", (session, candidate, prevented) ->
                Optional.of(settled -> new SubstitutedExecution(prevented, settled))), List.of());
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            TestSessionFactory.withRuleContributions(core, rules), "monk", "fool", "soldier", "imp");

        var settled = assertSubstitution(session);
        assertEquals(new SubstitutedExecution(session.ledger().executions().getFirst(), settled),
            session.ledger().factValues(SubstitutedExecution.class).getFirst());
    }

    private static ExecutionRecord assertSubstitution(GameSession session) {
        SessionTestAccess.beginMeeting(session, 0);
        session.beginMeetingDiscussion();
        var candidate = session.players().getFirst();
        var fool = session.players().get(1);
        var nomination = new NominationRecord(session.round(), session.currentTick(), session.players().get(2).id(),
            fool.id(), 17L);
        session.ledger().nomination(nomination);

        var attempted = session.executePlayerRecord(fool.id(), nomination.nominationId());

        assertFalse(attempted.died());
        assertTrue(fool.alive());
        assertFalse(candidate.alive());
        assertEquals(2, session.ledger().executions().size());
        var substitute = session.ledger().executions().getLast();
        assertTrue(substitute.died());
        assertEquals(candidate.id(), substitute.player());
        assertEquals(attempted.origin(), substitute.origin());
        assertEquals(1, session.meeting().executionAttemptsPerformed());
        return substitute;
    }

    private record SubstitutedExecution(ExecutionRecord prevented, ExecutionRecord settled) implements HistoryFact {}
}
