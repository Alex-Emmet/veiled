package net.methanium.veiled.game.history.meeting;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteStateChange;

public record BallotCheckpointRecord(long nominationId, List<UUID> order, List<Row> votes,
        int yesCount, int livingCount, int requiredCount, boolean qualified) implements net.methanium.veiled.game.history.HistoryFact {
    public BallotCheckpointRecord { order = List.copyOf(order); votes = List.copyOf(votes); }
    public record Row(UUID voter, VoteIntent shown, EffectiveVoteState counted, BaseVoteCause baseCause,
            List<VoteStateChange> changes) {
        public Row { changes = List.copyOf(changes); }
    }
}
