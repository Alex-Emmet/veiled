package net.methanium.veiled.game.mechanics.meeting.voting.state;

import java.util.List;

public record VoteEvaluation(VoteProgress progress, List<CountedVote> votes) {
    public VoteEvaluation { votes = List.copyOf(votes); }
}
