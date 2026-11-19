package net.methanium.veiled.game.history.role;

import java.util.List;
import java.util.UUID;

public record PairedRoleTransitionRecord(UUID transitionId, String sourceAbilityId,
        HistoricalIdentity firstBefore, HistoricalIdentity firstAfter,
        HistoricalIdentity secondBefore, HistoricalIdentity secondAfter, List<Long> roleChangeFactIds) implements net.methanium.veiled.game.history.HistoryFact {
    public PairedRoleTransitionRecord { roleChangeFactIds = List.copyOf(roleChangeFactIds); }
}
