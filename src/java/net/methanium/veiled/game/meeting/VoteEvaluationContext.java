package net.methanium.veiled.game.meeting;

import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;

public record VoteEvaluationContext(GameSession session, UUID nominee, Map<UUID, LockedVote> lockedVotes) {
    public BaseVoteState baseVote(UUID playerId) {
        LockedVote vote = lockedVotes.get(playerId);
        return vote == null ? BaseVoteState.UNLOCKED : vote.baseYes() ? BaseVoteState.YES : BaseVoteState.NO;
    }
}
