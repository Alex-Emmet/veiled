package net.methanium.veiled.game.history.query;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;

public final class HistoryTiming {
    private HistoryTiming() {}
    public static int displayRound(int round, MatchPhase phase) {
        return switch (phase) {
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> round + 1;
            case MORNING, FREE_DAY, MEETING, RETURN_HOME -> Math.max(1, round);
            case STARTING, GAME_END -> round;
        };
    }
}
