package net.methanium.veiled.game.history.action;

import net.methanium.veiled.game.history.role.HistoricalIdentity;

import java.util.List;

// Evidence captured at committed domain boundaries, never during speculative win evaluation.
public record ResultContextRecord(Kind kind, HistoricalIdentity actor, List<HistoricalIdentity> subjects,
        List<Long> affectedFactIds, String ruleId) implements net.methanium.veiled.game.history.HistoryFact {
    public enum Kind { VENDETTA_HOLD, GENERAL_OBJECTIVE, HITMAN_UNFINISHED, DEATH_DEFERRED, NIGHT_DEFERRED, FOOL_SURVIVAL, REDIRECTED_SUCCESSION, ABILITY_DEVOURED }
    public ResultContextRecord { subjects = List.copyOf(subjects); affectedFactIds = List.copyOf(affectedFactIds); }
}
