package net.methanium.veiled.game.mechanics.meeting.voting.state;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record VoteLockContext(GameSession session, GamePlayer voter) {
}
