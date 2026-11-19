package net.methanium.veiled.game.mechanics.win.rules;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.function.Function;
import net.methanium.veiled.game.session.state.GameSession;

public record MatchWinBlockerRule(String id, Stage stage, IgnorePolicy ignorePolicy,
        Function<GameSession, List<WinBlocker>> evaluate) {
    public enum Stage { BEFORE_ROLE_SUPPRESSIONS, AFTER_ROLE_SUPPRESSIONS }
    public enum IgnorePolicy { HONOR_REQUEST, ALWAYS_EVALUATE }
}
