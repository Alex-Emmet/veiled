package net.methanium.veiled.map;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.world.WorldState;

public final class MapCompatibilityAnalyzer {
    private final MapValidationService validation;

    public MapCompatibilityAnalyzer(MapValidationService validation) {
        this.validation = validation;
    }

    public MapCompatibilityReport analyze(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        ValidationReport report = validation.validateMatch(map, playerCount, config, worldState);
        MapStats stats = map == null ? null : new MapStats(map.playerSlots().size(),
            Math.min(config.configuredExecutionSlots(), map.executionPositions().size()),
            map.revision(), map.worldTemplateId(), worldState);
        return new MapCompatibilityReport(map, stats, report);
    }
}
