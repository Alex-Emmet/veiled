package net.methanium.veiled.map.publication;

import net.methanium.veiled.map.model.MapCapacity;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.validation.GameConfigValidator;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.MapDefinitionValidator;
import net.methanium.veiled.map.validation.MapGeometryValidator;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.infrastructure.world.WorldState;

public final class MapValidationService {
    private final MapDefinitionValidator definitions = new MapDefinitionValidator();
    private final MapGeometryValidator geometry = new MapGeometryValidator();

    public ValidationReport validateDefinition(MapDefinition map) {
        return validateDefinition(map, true);
    }

    public ValidationReport validateDefinition(MapDefinition map, boolean includeCartography) {
        var issues = definitionIssues(map, includeCartography);
        addExecutionCapacityWarning(issues, map, map == null ? null : map.gameDefaults(),
            "gameDefaults.configuredExecutionSlots");
        return new ValidationReport(issues);
    }

    private List<ValidationIssue> definitionIssues(MapDefinition map, boolean includeCartography) {
        var issues = new ArrayList<>(definitions.validate(map, includeCartography).issues());
        issues.addAll(geometry.validate(map).issues());
        return issues;
    }

    private static void addExecutionCapacityWarning(List<ValidationIssue> issues, MapDefinition map,
            GameConfig config, String path) {
        if (map == null || map.kind() != MapKind.MATCH || config == null
                || !GameConfigValidator.issues(config).isEmpty() || map.executionPositions().isEmpty()) return;
        int effective = MapCapacity.executionSlots(map, config);
        if (config.configuredExecutionSlots() > effective) {
            issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.capacity.execution_clamped", path,
                List.of(Integer.toString(config.configuredExecutionSlots()),
                    Integer.toString(map.executionPositions().size()), Integer.toString(effective))));
        }
    }

    public ValidationReport validateMatch(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        if (map != null && map.kind() != MapKind.MATCH) {
            return new ValidationReport(List.of(new ValidationIssue(IssueSeverity.ERROR, "map.kind.match_required", "kind")));
        }
        List<ValidationIssue> issues = definitionIssues(map, true);
        addExecutionCapacityWarning(issues, map, config, "configuredExecutionSlots");
        if (config == null) error(issues, "game.config.missing", "gameConfig");
        else if (!GameConfigValidator.issues(config).isEmpty()) error(issues, "game.config.invalid", "gameConfig");
        if (map != null && map.playerSlots().size() < playerCount) {
            error(issues, "map.capacity.players", "playerSlots");
        }
        if (worldState != WorldState.AVAILABLE) {
            error(issues, worldState == WorldState.PENDING ? "map.world.verifying" : "map.world.unavailable", "worldTemplateId");
        }
        return new ValidationReport(issues);
    }

    private static void error(List<ValidationIssue> issues, String code, String path) {
        issues.add(new ValidationIssue(IssueSeverity.ERROR, code, path));
    }
}
