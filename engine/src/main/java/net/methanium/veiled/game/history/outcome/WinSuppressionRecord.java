package net.methanium.veiled.game.history.outcome;

import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;

public record WinSuppressionRecord(int round, UUID source, String roleId, String suppressionId,
        Set<String> suppressedRuleIds, State state, Long executionBatchId) implements PassiveEvidenceFact {
    public enum State { ACTIVATED, CLEARED }
    public WinSuppressionRecord { suppressedRuleIds = Set.copyOf(suppressedRuleIds); }
}
