package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.meeting.BaseVoteCause;
import net.methanium.veiled.game.meeting.EffectiveVoteState;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.meeting.VoteStateChange;

public record BallotCheckpointRecord(long nominationId, List<UUID> order, List<Row> votes,
        int yesCount, int livingCount, int requiredCount, boolean qualified) {
    public BallotCheckpointRecord { order = List.copyOf(order); votes = List.copyOf(votes); }
    public record Row(UUID voter, VoteIntent shown, EffectiveVoteState counted, BaseVoteCause baseCause,
            List<VoteStateChange> changes) {
        public Row { changes = List.copyOf(changes); }
    }
}
