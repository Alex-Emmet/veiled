package net.methanium.veiled.game.mechanics.ability.policy;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;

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
