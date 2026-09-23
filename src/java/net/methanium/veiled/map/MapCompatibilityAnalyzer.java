package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.MapDefinitionValidator;
import net.methanium.veiled.map.validation.MapGeometryValidator;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.world.WorldState;

public final class MapCompatibilityAnalyzer {
    private final MapDefinitionValidator definitions = new MapDefinitionValidator();
    private final MapGeometryValidator geometry = new MapGeometryValidator();

    public MapCompatibilityReport analyze(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        List<ValidationIssue> issues = new ArrayList<>(definitions.validate(map).issues());
        issues.addAll(geometry.validate(map).issues());
        if (map != null && map.playerSlots().size() < playerCount) error(issues, "map.capacity.players", "playerSlots", "Map has fewer player slots than the lobby requires");
        if (map != null && map.executionPositions().size() < config.configuredExecutionSlots()) error(issues, "map.capacity.executions", "executionPositions", "Map has fewer execution positions than configured");
        if (worldState == WorldState.UNAVAILABLE || worldState == WorldState.FAILED) error(issues, "map.world.unavailable", "worldTemplateId", "Map world is unavailable");
        MapStats stats = map == null ? null : new MapStats(map.playerSlots().size(), map.executionPositions().size(), map.revision(), map.worldTemplateId(), worldState);
        return new MapCompatibilityReport(map, stats, new ValidationReport(issues));
    }

    private static void error(List<ValidationIssue> issues, String code, String path, String message) {
        issues.add(new ValidationIssue(IssueSeverity.ERROR, code, path, message));
    }
}
