package net.methanium.veiled.game.meeting;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public record BoardQualificationContext(GameSession session, GamePlayer owner, NominationSession nomination,
        VoteSession vote, VoteProgress progress) {
    public boolean baseYes(UUID player) {
        LockedVote locked = vote.lockedVotes().get(player);
        return locked != null && locked.baseYes();
    }
}
