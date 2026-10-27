package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.MeetingState;

public final class ActionWindowRules {
    private ActionWindowRules() {}

    public static boolean allows(GameSession session, ActionWindow window) {
        return switch (window) {
            case NONE -> false;
            case FREE_DAY -> session.phase() == MatchPhase.FREE_DAY;
            case OPEN_DAY -> session.phase() == MatchPhase.FREE_DAY
                || session.phase() == MatchPhase.MEETING
                    && session.meeting().state() == MeetingState.DISCUSSION;
            case NIGHT -> session.phase() == MatchPhase.NIGHT_SELECTION;
            case ANY_TIME -> session.phase() != MatchPhase.STARTING && session.phase() != MatchPhase.GAME_END
                && session.phase() != MatchPhase.NIGHT_RESOLUTION;
        };
    }

    public static boolean isDaytime(ActionWindow window) {
        return window == ActionWindow.FREE_DAY || window == ActionWindow.OPEN_DAY || window == ActionWindow.ANY_TIME;
    }
}
