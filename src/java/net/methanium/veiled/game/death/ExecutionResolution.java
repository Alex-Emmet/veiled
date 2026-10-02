package net.methanium.veiled.game.death;

import java.util.List;

import net.methanium.veiled.game.history.ExecutionRecord;

public record ExecutionResolution(ExecutionRecord execution, List<DeathRecord> deaths) {
    public ExecutionResolution {
        deaths = List.copyOf(deaths);
    }
}
