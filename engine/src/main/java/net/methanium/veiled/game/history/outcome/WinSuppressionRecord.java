package net.methanium.veiled.game.history.outcome;

import java.util.Set;
import java.util.UUID;

public record WinSuppressionRecord(int round, UUID source, String roleId, String suppressionId,
        Set<String> suppressedRuleIds, State state, Long executionBatchId) implements net.methanium.veiled.game.history.HistoryFact {
    public enum State { ACTIVATED, CLEARED }
    public WinSuppressionRecord { suppressedRuleIds = Set.copyOf(suppressedRuleIds); }
}
