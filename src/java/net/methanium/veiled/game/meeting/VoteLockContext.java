package net.methanium.veiled.game.meeting;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public record VoteLockContext(GameSession session, GamePlayer voter) {
}
