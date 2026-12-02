package net.methanium.veiled.game.mechanics.meeting.voting.state;

import java.util.List;
import java.util.UUID;

public record CountedVote(UUID voter, VoteIntent shown, EffectiveVoteState counted, BaseVoteCause baseCause,
        List<VoteStateChange> changes, List<FirstYesVoteRule> pendingConsumptions) {
    public CountedVote {
        changes = List.copyOf(changes);
        pendingConsumptions = List.copyOf(pendingConsumptions);
    }
}
