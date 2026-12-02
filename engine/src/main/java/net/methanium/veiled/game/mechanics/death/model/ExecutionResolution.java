package net.methanium.veiled.game.mechanics.death.model;

import java.util.List;

import net.methanium.veiled.game.history.life.ExecutionRecord;

public record ExecutionResolution(ExecutionRecord execution, List<DeathRecord> deaths) {
    public ExecutionResolution {
        deaths = List.copyOf(deaths);
    }
}
