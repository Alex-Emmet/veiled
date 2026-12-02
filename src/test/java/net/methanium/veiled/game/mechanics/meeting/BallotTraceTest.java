package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.ButlerVoteSnapshot;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.LockedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteEvaluationContext;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BallotTraceTest {
    @Test
    void butlerUsesMastersBaseVoteAndKeepsExplanationThroughNamedWrapper() {
        UUID master = UUID.randomUUID();
        var modifier = VoteModifierSnapshot.named("butler", new ButlerVoteSnapshot(master));
        var pending = new VoteEvaluationContext(null, null, Map.of());
        assertEquals(EffectiveVoteState.PENDING, modifier.modify(EffectiveVoteState.YES, pending));
        assertEquals("master_unlocked", modifier.explainChange(EffectiveVoteState.YES,
            EffectiveVoteState.PENDING, pending).reasonId());

        var masterVote = new LockedVote(master, VoteIntent.YES, false, false, false, 0, null, null, List.of());
        var locked = new VoteEvaluationContext(null, null, Map.of(master, masterVote));
        assertEquals(EffectiveVoteState.NO, modifier.modify(EffectiveVoteState.YES, locked));
        assertEquals("master_without_base_yes", modifier.explainChange(EffectiveVoteState.YES,
            EffectiveVoteState.NO, locked).reasonId());
    }

    @Test
    void lastGhostVoteRemainsAnEligibleBaseYes() {
        var vote = new LockedVote(UUID.randomUUID(), VoteIntent.YES, false, true, true, 0,
            null, null, List.of());
        assertEquals(BaseVoteCause.GHOST_VOTE_SPENT, vote.baseCause());
        assertEquals(true, vote.baseYes());
    }
}
