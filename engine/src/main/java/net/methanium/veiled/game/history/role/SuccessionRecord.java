package net.methanium.veiled.game.history.role;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.history.life.ExecutionRecord;

import java.util.List;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;

public record SuccessionRecord(Source source, HistoricalIdentity predecessor,
        HistoricalIdentity successorBefore, HistoricalIdentity successorAfter,
        DeathRecord triggeringDeath, ExecutionRecord triggeringExecution, List<Long> evidenceFactIds) implements net.methanium.veiled.game.history.HistoryFact {
    public sealed interface Source permits Ability, PotentialManRedirection {}

    public record Ability(String id) implements Source {}

    public record PotentialManRedirection(HistoricalIdentity redirectedPlayer, long redirectFactId) implements Source {}

    public SuccessionRecord { evidenceFactIds = List.copyOf(evidenceFactIds); }
}
