package net.methanium.veiled.game.meeting;

import java.util.List;

public record VoteEvaluation(VoteProgress progress, List<CountedVote> votes) {
    public VoteEvaluation { votes = List.copyOf(votes); }
}
