package net.methanium.veiled.map.validation;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.config.validation.GameConfigValidator;

public final class MapDefinitionValidator {
    public ValidationReport validate(MapDefinition map) {
        return validate(map, true);
    }

    public ValidationReport validate(MapDefinition map, boolean includeCartography) {
        List<ValidationIssue> issues = new ArrayList<>();
        if (map == null) return new ValidationReport(List.of(new ValidationIssue(IssueSeverity.ERROR, "map.missing", "")));
        if (map.schemaVersion() != MapDefinition.CURRENT_SCHEMA) error(issues, "map.schema.unsupported", "schemaVersion");
        if (!MapIds.valid(map.id())) error(issues, "map.id.invalid", "id");
        if (map.displayName() == null || map.displayName().isBlank()) error(issues, "map.name.missing", "displayName");
        if (map.worldTemplateId() == null || map.worldTemplateId().isBlank()) error(issues, "map.world.missing", "worldTemplateId");
        if (map.playArea() == null) error(issues, "map.play_area.missing", "playArea");
        if (map.verticalBounds() == null) error(issues, "map.vertical_bounds.missing", "verticalBounds");
        if (map.daySpawn() == null) error(issues, "map.spawn.day_missing", "daySpawn");
        if (map.kind() == MapKind.MATCH) {
            validateMatch(map, issues);
            if (map.gameDefaults() == null) {
                error(issues, "map.game_defaults.missing", "gameDefaults");
            } else if (!GameConfigValidator.issues(map.gameDefaults()).isEmpty()) {
                error(issues, "map.game_defaults.invalid", "gameDefaults");
            }
        } else {
            if (map.meetingArea() != null) error(issues, "map.lobby.meeting_area", "meetingArea");
            if (!map.playerSlots().isEmpty()) error(issues, "map.lobby.slots", "playerSlots");
            if (!map.executionPositions().isEmpty()) error(issues, "map.lobby.executions", "executionPositions");
        }
        if (includeCartography && map.cartography() != null) issues.addAll(
            new net.methanium.veiled.map.cartography.validation.CartographyValidator().validate(map.cartography()).issues());
        issues.addAll(PathBindingValidation.issues(map));
        return new ValidationReport(issues);
    }

    private static void validateMatch(MapDefinition map, List<ValidationIssue> issues) {
        if (map.meetingArea() == null) error(issues, "map.meeting_area.missing", "meetingArea");
        if (map.playerSlots().isEmpty()) error(issues, "map.slots.empty", "playerSlots");
        for (int index = 0; index < map.playerSlots().size(); index++) {
            PlayerSlot slot = map.playerSlots().get(index);
            String path = "playerSlots[" + index + "]";
            if (slot == null) { error(issues, "map.slot.missing", path); continue; }
            if (slot.house() == null) error(issues, "map.slot.house.missing", path + ".house");
            if (slot.meetingSeat() == null) error(issues, "map.slot.seat.missing", path + ".meetingSeat");
        }
        if (map.executionPositions().isEmpty()) error(issues, "map.executions.empty", "executionPositions");
    }

    private static void error(List<ValidationIssue> issues, String code, String path) {
        issues.add(new ValidationIssue(IssueSeverity.ERROR, code, path));
    }
}
