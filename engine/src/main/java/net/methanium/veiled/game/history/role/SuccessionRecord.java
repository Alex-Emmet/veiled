package net.methanium.veiled.game.history.role;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.history.life.ExecutionRecord;

import java.util.List;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;

public record SuccessionRecord(String sourceAbilityId, HistoricalIdentity predecessor,
        HistoricalIdentity successorBefore, HistoricalIdentity successorAfter,
        DeathRecord triggeringDeath, ExecutionRecord triggeringExecution, List<Long> evidenceFactIds) implements net.methanium.veiled.game.history.HistoryFact {
    public SuccessionRecord { evidenceFactIds = List.copyOf(evidenceFactIds); }
}
