package net.methanium.veiled.presentation.recap.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;

public record BallotVoterView(UUID player, BallotEntryStatus status, VoteIntent shown,
        EffectiveVoteState counted, List<RecapMessage> reasons) {
    public BallotVoterView {
        Objects.requireNonNull(player); Objects.requireNonNull(status);
        reasons = List.copyOf(reasons);
        if (status == BallotEntryStatus.NOT_REACHED) {
            if (shown != null || counted != null || !reasons.isEmpty()) throw new IllegalArgumentException("Unreached voter has a vote");
        } else if (shown == null || counted == null
                || (status == BallotEntryStatus.PENDING_AT_CLOSE) != (counted == EffectiveVoteState.PENDING)) {
            throw new IllegalArgumentException("Invalid ballot entry");
        }
    }
}
