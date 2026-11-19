package net.methanium.veiled.game.mechanics.meeting.voting.state;

import net.methanium.veiled.game.session.state.*;

import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;

public record VoteEvaluationContext(GameSession session, UUID nominee, Map<UUID, LockedVote> lockedVotes) {
    public BaseVoteState baseVote(UUID playerId) {
        LockedVote vote = lockedVotes.get(playerId);
        return vote == null ? BaseVoteState.UNLOCKED : vote.baseYes() ? BaseVoteState.YES : BaseVoteState.NO;
    }
}
