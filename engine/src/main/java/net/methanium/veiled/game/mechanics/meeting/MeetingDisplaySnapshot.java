package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record MeetingDisplaySnapshot(
        long nominationId,
        UUID nominee,
        List<UUID> order,
        List<ShownVote> lockedVotes,
        UUID currentVoter,
        long turnTicksRemaining,
        boolean settling) {

    public MeetingDisplaySnapshot {
        order = List.copyOf(order);
        lockedVotes = List.copyOf(lockedVotes);
    }

    public boolean sameContent(MeetingDisplaySnapshot other) {
        return other != null
            && nominationId == other.nominationId
            && Objects.equals(nominee, other.nominee)
            && order.equals(other.order)
            && lockedVotes.equals(other.lockedVotes)
            && Objects.equals(currentVoter, other.currentVoter)
            && settling == other.settling;
    }

    public record ShownVote(UUID voter, VoteIntent intent) {}
}
