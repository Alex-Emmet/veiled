package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.config.GameConfigValidator;

public final class MapDefinitionValidator {
    public ValidationReport validate(MapDefinition map) {
        List<ValidationIssue> issues = new ArrayList<>();
        if (map == null) return report(issues, "map.missing", "", "Map is missing");
        if (map.schemaVersion() != MapDefinition.CURRENT_SCHEMA) error(issues, "map.schema.unsupported", "schemaVersion", "Unsupported map schema");
        if (map.id() == null || !map.id().matches("[a-z0-9_-]+")) error(issues, "map.id.invalid", "id", "Map ID is invalid");
        if (map.displayName() == null || map.displayName().isBlank()) error(issues, "map.name.missing", "displayName", "Map display name is missing");
        if (map.worldTemplateId() == null || map.worldTemplateId().isBlank()) error(issues, "map.world.missing", "worldTemplateId", "World template is missing");
        if (map.playArea() == null) error(issues, "map.play_area.missing", "playArea", "Play area is missing");
        if (map.daySpawn() == null) error(issues, "map.spawn.day_missing", "daySpawn", "Day spawn is missing");
        if (map.meetingArea() == null) error(issues, "map.meeting_area.missing", "meetingArea", "Meeting centre and radius are missing");
        if (map.playerSlots().isEmpty()) error(issues, "map.slots.empty", "playerSlots", "Map has no player slots");
        for (int index = 0; index < map.playerSlots().size(); index++) {
            PlayerSlot slot = map.playerSlots().get(index);
            String path = "playerSlots[" + index + "]";
            if (slot == null) { error(issues, "map.slot.missing", path, "Player slot is missing"); continue; }
            if (slot.house() == null) error(issues, "map.slot.house.missing", path + ".house", "Player slot has no house");
            if (slot.meetingSeat() == null) error(issues, "map.slot.seat.missing", path + ".meetingSeat", "Player slot has no meeting seat");
        }
        if (map.executionPositions().isEmpty()) error(issues, "map.executions.empty", "executionPositions", "Map has no execution positions");
        if (map.gameDefaults() == null) {
            error(issues, "map.game_defaults.missing", "gameDefaults", "Map game defaults are missing");
        } else {
            for (String message : GameConfigValidator.errors(map.gameDefaults())) {
                error(issues, "map.game_defaults.invalid", "gameDefaults", message);
            }
        }
        return new ValidationReport(issues);
    }

    private static ValidationReport report(List<ValidationIssue> issues, String code, String path, String message) {
        error(issues, code, path, message);
        return new ValidationReport(issues);
    }
    private static void error(List<ValidationIssue> issues, String code, String path, String message) {
        issues.add(new ValidationIssue(IssueSeverity.ERROR, code, path, message));
    }
}
