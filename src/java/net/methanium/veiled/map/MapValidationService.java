package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigValidator;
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
        if (map != null && map.kind() != MapKind.MATCH) {
            return new ValidationReport(List.of(new ValidationIssue(IssueSeverity.ERROR, "map.kind.match_required", "kind")));
        }
        List<ValidationIssue> issues = new ArrayList<>(validateDefinition(map).issues());
        if (config == null) error(issues, "game.config.missing", "gameConfig");
        else if (!GameConfigValidator.issues(config).isEmpty()) error(issues, "game.config.invalid", "gameConfig");
        if (map != null && map.playerSlots().size() < playerCount) {
            error(issues, "map.capacity.players", "playerSlots");
        }
        if (worldState != WorldState.AVAILABLE) {
            error(issues, "map.world.unavailable", "worldTemplateId");
        }
        return new ValidationReport(issues);
    }

    private static void error(List<ValidationIssue> issues, String code, String path) {
        issues.add(new ValidationIssue(IssueSeverity.ERROR, code, path));
    }
}
