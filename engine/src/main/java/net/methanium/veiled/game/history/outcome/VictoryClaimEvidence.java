package net.methanium.veiled.game.history.outcome;

import java.util.List;
import java.util.UUID;

/** Values captured at the actual outcome boundary, not recomputed for presentation. */
public record VictoryClaimEvidence(String ruleId, UUID owner, int ownerGeneration, UUID target, String namedRoleId,
        Long quantity, List<Long> supportingFactIds) implements net.methanium.veiled.game.history.HistoryFact {
    public VictoryClaimEvidence { supportingFactIds = List.copyOf(supportingFactIds); }
}
