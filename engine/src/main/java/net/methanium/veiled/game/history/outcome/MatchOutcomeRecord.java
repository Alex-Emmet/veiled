package net.methanium.veiled.game.history.outcome;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.role.PlayerFinalState;

import java.util.List;
import net.methanium.veiled.game.session.state.GameOutcome;

public record MatchOutcomeRecord(GameOutcome outcome, long evaluatedAfterFactId,
        List<PlayerFinalState> players) implements net.methanium.veiled.game.history.HistoryFact {
    public MatchOutcomeRecord { players = List.copyOf(players); }
}
