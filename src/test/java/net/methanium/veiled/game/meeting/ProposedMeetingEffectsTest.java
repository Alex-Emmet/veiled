package net.methanium.veiled.game.meeting;

import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect;
import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementResolver;
import net.methanium.veiled.game.mechanics.meeting.nomination.NominationSession;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesConsumption;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.meeting.voting.state.LockedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.meeting.*;

class ProposedMeetingEffectsTest {
    @Test void firstYesEffectsArePureAndConsumeSequentiallyAcrossNominations() {
        var session = TestSessionFactory.createConfiguredRoles("doubter", "ballot_thief", "headsman", "soldier", "monk");
        var voter = session.players().getFirst();
        var doubter = new FirstYesVoteRule(voter.id(), voter.id(), "doubter", "doubter_vote", 0, 10);
        var thief = new FirstYesVoteRule(session.players().get(1).id(), voter.id(), "thief", "ballot_thief_choose", 0, 20);
        for (int nomination = 0; nomination < 3; nomination++) {
            var vote = new VoteSession(new NominationSession(nomination, voter.id(), session.players().get(2).id()), List.of(voter.id()));
            var locked = new LockedVote(voter.id(), VoteIntent.YES, true, true, false, 0, null, null, List.of(thief, doubter));
            vote.lock(locked);
            var resolver = new VoteResolver();
            var first = resolver.resolveProgress(session, vote);
            assertEquals(nomination < 2 ? EffectiveVoteState.NO : EffectiveVoteState.YES, first.effectiveVotes().get(voter.id()));
            assertEquals(first, resolver.resolveProgress(session, vote));
            var consumed = resolver.consumedBy(session, vote, locked);
            assertEquals(nomination < 2 ? 1 : 0, consumed.size());
            if (!consumed.isEmpty()) {
                assertEquals(nomination == 0 ? "doubter" : "thief", consumed.getFirst().id());
                session.ledger().causalFact(session.factContext(), new FirstYesConsumption(0, nomination, consumed.getFirst()));
            }
        }
    }

    @Test void pendingButlerAndExhaustedDeadVotesDoNotConsumeAFirstYesRule() {
        var session = TestSessionFactory.createConfiguredRoles("doubter", "butler", "headsman", "soldier", "monk");
        var voter = session.players().getFirst().id();
        var master = session.players().get(1).id();
        var rule = new FirstYesVoteRule(voter, voter, "first", "doubter_vote", 0, 10);
        VoteModifierSnapshot butler = (input, context) -> switch (context.baseVote(master)) {
            case UNLOCKED -> EffectiveVoteState.PENDING;
            case YES -> input;
            case NO -> EffectiveVoteState.NO;
        };
        var vote = new VoteSession(master, List.of(voter, master));
        var locked = new LockedVote(voter, VoteIntent.YES, true, true, false, 0, null, null, List.of(rule, butler));
        vote.lock(locked);
        var resolver = new VoteResolver();
        assertEquals(EffectiveVoteState.PENDING, resolver.resolveProgress(session, vote).effectiveVotes().get(voter));
        assertTrue(resolver.consumedBy(session, vote, locked).isEmpty());
        vote.lock(new LockedVote(master, VoteIntent.YES, true, true, false, 1, null, null, List.of()));
        assertEquals(EffectiveVoteState.NO, resolver.resolveProgress(session, vote).effectiveVotes().get(voter));
        assertEquals(List.of(rule), resolver.consumedBy(session, vote, locked));
        var exhausted = new LockedVote(voter, VoteIntent.YES, false, false, false, 0, null, null, List.of(rule));
        vote.lock(exhausted);
        assertTrue(resolver.consumedBy(session, vote, exhausted).isEmpty());
    }

    @Test void overeagerChangesAdmissionOnlyAndExplicitBypassesStillWork() {
        var session = TestSessionFactory.createConfiguredRoles("overeager", "soldier", "headsman", "monk", "empath");
        var nomination = new NominationSession(1, session.players().getFirst().id(), session.players().get(1).id());
        nomination.requireAdditionalYes(1);
        var vote = new VoteSession(nomination, List.of());
        vote.setProgress(new VoteProgress(java.util.Map.of(), 3, 5, 3, true));
        var placement = new BoardPlacementResolver().resolve(session, vote);
        assertEquals(4, placement.requiredForQualification());
        assertEquals(3, placement.placementScore());
        assertFalse(placement.qualifies());
        nomination.addPlacementEffect(new BoardPlacementEffect(session.players().getFirst().id(), "test_bypass",
            BoardPlacementEffect.ActivationKind.NOMINATION, true, 0));
        assertTrue(new BoardPlacementResolver().resolve(session, vote).qualifies());
    }
}
