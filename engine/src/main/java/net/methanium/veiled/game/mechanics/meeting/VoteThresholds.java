package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class VoteThresholds {
    private VoteThresholds() {}

    public static int livingPlayers(GameSession session) {
        return Math.toIntExact(session.players().stream().filter(session.participation()::countsTowardVoteThreshold).count());
    }

    public static int requiredYes(GameSession session) {
        return requiredYes(livingPlayers(session));
    }

    public static int requiredYes(int livingPlayers) {
        if (livingPlayers < 0) throw new IllegalArgumentException("livingPlayers < 0");
        return (livingPlayers + 1) / 2;
    }
}
