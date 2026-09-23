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

public final class MapValidationService {
    private final MapDefinitionValidator definitions = new MapDefinitionValidator();
    private final MapGeometryValidator geometry = new MapGeometryValidator();

    public ValidationReport validateDefinition(MapDefinition map) {
        List<ValidationIssue> issues = new ArrayList<>(definitions.validate(map).issues());
        issues.addAll(geometry.validate(map).issues());
        return new ValidationReport(issues);
    }

    public ValidationReport validateMatch(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        List<ValidationIssue> issues = new ArrayList<>(validateDefinition(map).issues());
        if (map != null && map.playerSlots().size() < playerCount) {
            error(issues, "map.capacity.players", "playerSlots", "Map has fewer player slots than required");
        }
        if (map != null && map.executionPositions().size() < config.configuredExecutionSlots()) {
            error(issues, "map.capacity.executions", "executionPositions", "Not enough execution positions");
        }
        if (worldState == WorldState.UNAVAILABLE || worldState == WorldState.FAILED) {
            error(issues, "map.world.unavailable", "worldTemplateId", "Map world is unavailable");
        }
        return new ValidationReport(issues);
    }

    private static void error(List<ValidationIssue> issues, String code, String path, String message) {
        issues.add(new ValidationIssue(IssueSeverity.ERROR, code, path, message));
    }
}
