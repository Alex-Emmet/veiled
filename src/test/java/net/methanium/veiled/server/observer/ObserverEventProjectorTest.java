package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.meeting.BallotCheckpointRecord;
import net.methanium.veiled.game.history.meeting.BallotCloseRecord;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.network.view.observer.ObserverEvent;

class ObserverEventProjectorTest {
    private record TestFact(String value) implements net.methanium.veiled.game.history.HistoryFact {}
    private static final FactContext MEETING = new FactContext(2, MatchPhase.MEETING, 5);

    @Test void checkpointDistinguishesShownAndCountedWithoutPublishingOutcomeBeforeClose() {
        var ledger = new MatchLedger(); var projector = new ObserverEventProjector(); var player = UUID.randomUUID();
        ledger.causalFact(MEETING, new BallotCheckpointRecord(7, List.of(player),
            List.of(new BallotCheckpointRecord.Row(player, VoteIntent.YES, EffectiveVoteState.NO,
                BaseVoteCause.LIVING_VOTE, List.of())), 0, 1, 1, false));
        ledger.voteOutcome(2, 7, 5, player, List.of(player), List.of(), 0, 1, 1, false, 0, false, List.of(), null);
        projector.advance(ledger);
        assertEquals(1, projector.snapshot().size());
        var checkpoint = assertInstanceOf(ObserverEvent.Checkpoint.class, projector.snapshot().getFirst().detail());
        assertEquals(VoteIntent.YES, checkpoint.rows().getFirst().shown());
        assertEquals(EffectiveVoteState.NO, checkpoint.rows().getFirst().counted());
        ledger.causalFact(MEETING, new BallotCloseRecord(7, BallotCloseRecord.Status.COMPLETED,
            new BoardUpdate.Rejected(BoardUpdate.RejectionReason.PASSING_THRESHOLD_NOT_MET, 1)));
        projector.advance(ledger);
        assertInstanceOf(ObserverEvent.Outcome.class, projector.snapshot().getLast().detail());
    }

    @Test void interruptedBallotDoesNotPublishPendingOutcome() {
        var ledger = new MatchLedger(); var projector = new ObserverEventProjector(); var player = UUID.randomUUID();
        ledger.voteOutcome(2, 8, 5, player, List.of(), List.of(), 0, 1, 1, false, 0, false, List.of(), null);
        ledger.causalFact(MEETING, new BallotCloseRecord(8, BallotCloseRecord.Status.INTERRUPTED_BY_MATCH_END, null));
        projector.advance(ledger);
        assertEquals(1, projector.snapshot().size());
        assertInstanceOf(ObserverEvent.Interrupted.class, projector.snapshot().getFirst().detail());
    }
    @Test void recordedResolutionUsesItsFactAndDoesNotProjectUnrelatedSecrets() {
        var ledger = new MatchLedger(); var projector = new ObserverEventProjector();
        var actor = UUID.randomUUID(); var execution = UUID.randomUUID();
        ledger.causalFact(MEETING, new TestFact("private information truth"));
        ledger.causalFact(MEETING, new net.methanium.veiled.game.history.action.ActionResolutionRecord(
            new net.methanium.veiled.game.history.action.ActionExecutionId(execution), actor, UUID.randomUUID(), "imp_kill",
            2, MatchPhase.NIGHT_SELECTION, net.methanium.veiled.game.history.action.ActionResolutionStatus.NO_EFFECT, List.of()));
        projector.advance(ledger);
        assertEquals(1, projector.snapshot().size());
        var event = projector.snapshot().getFirst();
        assertEquals(2, event.factId());
        var detail = assertInstanceOf(ObserverEvent.ActionResolution.class, event.detail());
        assertEquals(execution, detail.executionId());
        assertEquals(net.methanium.veiled.game.history.action.ActionResolutionStatus.NO_EFFECT, detail.status());
    }

}
