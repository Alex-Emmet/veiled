package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;

public record PairedRoleTransitionRecord(UUID transitionId, String sourceAbilityId,
        HistoricalIdentity firstBefore, HistoricalIdentity firstAfter,
        HistoricalIdentity secondBefore, HistoricalIdentity secondAfter, List<Long> roleChangeFactIds) {
    public PairedRoleTransitionRecord { roleChangeFactIds = List.copyOf(roleChangeFactIds); }
}
