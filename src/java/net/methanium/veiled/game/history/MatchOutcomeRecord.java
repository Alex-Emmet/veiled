package net.methanium.veiled.game.history;

import java.util.List;
import net.methanium.veiled.game.GameOutcome;

public record MatchOutcomeRecord(GameOutcome outcome, long evaluatedAfterFactId,
        List<PlayerFinalState> players) {
    public MatchOutcomeRecord { players = List.copyOf(players); }
}
