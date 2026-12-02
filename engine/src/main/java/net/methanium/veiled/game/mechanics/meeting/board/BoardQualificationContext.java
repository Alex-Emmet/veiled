package net.methanium.veiled.game.mechanics.meeting.board;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.meeting.VoteSession;

import net.methanium.veiled.game.mechanics.meeting.nomination.NominationSession;
import net.methanium.veiled.game.mechanics.meeting.voting.state.LockedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;

import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record BoardQualificationContext(GameSession session, GamePlayer owner, NominationSession nomination,
        VoteSession vote, VoteProgress progress) {
    public boolean baseYes(UUID player) {
        LockedVote locked = vote.lockedVotes().get(player);
        return locked != null && locked.baseYes();
    }
}
