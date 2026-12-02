package net.methanium.veiled.map.publication;

import net.methanium.veiled.map.model.MapCapacity;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapStats;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.infrastructure.world.WorldState;

public final class MapCompatibilityAnalyzer {
    private final MapValidationService validation;

    public MapCompatibilityAnalyzer(MapValidationService validation) {
        this.validation = validation;
    }

    public MapCompatibilityReport analyze(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        ValidationReport report = validation.validateMatch(map, playerCount, config, worldState);
        MapStats stats = map == null ? null : new MapStats(map.playerSlots().size(),
            MapCapacity.executionSlots(map, config),
            map.revision(), map.worldTemplateId(), worldState);
        return new MapCompatibilityReport(map, stats, report);
    }
}
