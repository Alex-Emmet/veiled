package net.methanium.veiled.game.mechanics.meeting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesConsumption;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class MeetingVoteEffectsIndexTest {
    @Test
    void liveRulesVisitOnlyTheCurrentVoterBucketAndUseCurrentSeatOrder() {
        var session = TestSessionFactory.createConfiguredRoles("doubter", "monk", "headsman");
        var first = session.players().getFirst();
        var second = session.players().get(1);
        var voter = session.players().getLast().id();
        var firstRule = new FirstYesVoteRule(first.id(), voter, "z", "first", 0, 10);
        var secondRule = new FirstYesVoteRule(second.id(), voter, "a", "second", 0, 10);
        var sameSeatRule = new FirstYesVoteRule(first.id(), voter, "a", "first", 0, 10);
        var priorityRule = new FirstYesVoteRule(second.id(), voter, "priority", "second", 0, 5);
        var candidates = List.of(secondRule, firstRule, sameSeatRule, priorityRule);
        for (var rule : candidates)
            session.ledger().recordFact(session.factContext(), rule);

        var visits = new ArrayList<FirstYesVoteRule>();
        var effects = session.voteEffects();
        assertEquals(List.of(priorityRule, sameSeatRule, firstRule, secondRule), effects.forVoter(voter, visits::add));
        assertEquals(candidates, visits);

        for (int index = 0; index < 512; index++) {
            session.ledger().recordFact(session.factContext(), new Unrelated(index));
            session.ledger().recordFact(session.factContext(),
                new FirstYesVoteRule(voter, second.id(), "different_voter", "ignored", 0, 10));
            session.ledger().recordFact(session.factContext(),
                new FirstYesVoteRule(voter, voter, "future", "ignored", index + 1, 10));
        }
        visits.clear();
        assertEquals(referenceRules(session, voter), effects.forVoter(voter, visits::add));
        assertEquals(candidates, visits);

        int firstSeat = first.seatIndex();
        first.setSeatIndex(second.seatIndex());
        second.setSeatIndex(firstSeat);
        assertEquals(List.of(priorityRule, secondRule, sameSeatRule, firstRule), effects.forVoter(voter));
        assertEquals(referenceRules(session, voter), effects.forVoter(voter));
    }

    @Test
    void roundAdvanceRetiresOnlyOldLiveEntriesAndConsumptionStaysRoundScoped() {
        var session = TestSessionFactory.createConfiguredRoles("doubter", "monk", "headsman");
        var voter = session.players().getFirst().id();
        var oldRule = new FirstYesVoteRule(voter, voter, "shared", "test", 0, 10);
        var nextRule = new FirstYesVoteRule(voter, voter, "shared", "test", 1, 10);
        var laterRule = new FirstYesVoteRule(voter, voter, "later", "test", 2, 10);
        var ledger = session.ledger();
        var effects = session.voteEffects();

        try (var capture = ledger.captureFacts(id -> assertEquals(List.of(oldRule), effects.forVoter(voter)))) {
            ledger.recordFact(session.factContext(), oldRule);
        }
        ledger.recordFact(session.factContext(), nextRule);
        ledger.recordFact(session.factContext(), laterRule);
        assertFalse(effects.consumed(oldRule));
        try (var capture = ledger.captureFacts(id -> assertTrue(effects.consumed(oldRule)))) {
            ledger.recordFact(session.factContext(), new FirstYesConsumption(0, 2, oldRule));
        }

        SessionTestAccess.advanceRound(session);
        assertEquals(List.of(nextRule), effects.forVoter(voter));
        assertTrue(ledger.meetingRulesForVoter(0, voter).isEmpty());
        assertFalse(effects.consumed(oldRule));
        assertFalse(effects.consumed(nextRule));
        assertEquals(List.of(laterRule), ledger.meetingRulesForVoter(2, voter));
        assertEquals(List.of(oldRule, nextRule, laterRule), ledger.factValues(FirstYesVoteRule.class));
        assertEquals(1, ledger.facts(FirstYesConsumption.class).size());
    }

    private static List<FirstYesVoteRule> referenceRules(GameSession session, UUID voter) {
        return session.ledger().timeline().stream().map(RecordedFact::value)
            .filter(FirstYesVoteRule.class::isInstance).map(FirstYesVoteRule.class::cast)
            .filter(rule -> rule.meetingRound() == session.round() && rule.affectedVoter().equals(voter))
            .sorted(Comparator.comparingInt(FirstYesVoteRule::priority)
                .thenComparingInt(rule -> session.player(rule.source()).seatIndex())
                .thenComparing(FirstYesVoteRule::id))
            .toList();
    }

    private record Unrelated(int marker) implements HistoryFact {}
}
