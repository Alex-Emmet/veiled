package net.methanium.veiled.network.view.observer;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

public record ObserverEvent(long factId, int round, MatchPhase phase, Detail detail) {
    public sealed interface Detail permits LockedVote, Checkpoint, Outcome, Interrupted, ActionResolution {}
    public record LockedVote(long nominationId, UUID voter, VoteIntent shown, long sequence) implements Detail {}
    public record Checkpoint(long nominationId, List<Row> rows) implements Detail {
        public Checkpoint { rows = List.copyOf(rows); }
    }
    public record Row(UUID voter, VoteIntent shown, EffectiveVoteState counted, BaseVoteCause baseCause,
            List<String> changes) {
        public Row { changes = List.copyOf(changes); }
    }
    public enum BoardDisposition { ADDED, REPLACED, REJECTED }
    public record Outcome(long nominationId, UUID nominee, int yesVotes, int requiredVotes,
            boolean qualified, int placementScore, BoardDisposition board) implements Detail {}
    public record Interrupted(long nominationId) implements Detail {}
    public record ActionResolution(UUID executionId, UUID actor, String abilityId,
            ActionResolutionStatus status, boolean interruptedAfterEffects) implements Detail {
        public ActionResolution {
            if (interruptedAfterEffects && status != ActionResolutionStatus.INTERRUPTED)
                throw new IllegalArgumentException("Committed interruption flag requires interruption status");
        }
    }
}
