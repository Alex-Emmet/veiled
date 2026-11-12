package net.methanium.veiled.game.history;

import java.util.List;
import net.methanium.veiled.game.death.DeathRecord;

public record SuccessionRecord(String sourceAbilityId, HistoricalIdentity predecessor,
        HistoricalIdentity successorBefore, HistoricalIdentity successorAfter,
        DeathRecord triggeringDeath, ExecutionRecord triggeringExecution, List<Long> evidenceFactIds) {
    public SuccessionRecord { evidenceFactIds = List.copyOf(evidenceFactIds); }
}
