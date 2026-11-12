package net.methanium.veiled.game.history;

import java.util.List;

// Evidence captured at committed domain boundaries, never during speculative win evaluation.
public record ResultContextRecord(Kind kind, HistoricalIdentity actor, List<HistoricalIdentity> subjects,
        List<Long> affectedFactIds, String ruleId) {
    public enum Kind { VENDETTA_HOLD, GENERAL_OBJECTIVE, HITMAN_UNFINISHED, DEATH_DEFERRED, NIGHT_DEFERRED, FOOL_SURVIVAL, REDIRECTED_SUCCESSION, ABILITY_DEVOURED }
    public ResultContextRecord { subjects = List.copyOf(subjects); affectedFactIds = List.copyOf(affectedFactIds); }
}
