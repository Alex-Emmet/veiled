package net.methanium.veiled.game.meeting;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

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
