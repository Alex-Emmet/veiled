package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;

public final class MapGeometryValidator {
    public ValidationReport validate(MapDefinition map) {
        List<ValidationIssue> issues = new ArrayList<>();
        if (map == null || map.playArea() == null) return new ValidationReport(issues);
        CircularPlayArea area = map.playArea();
        requireInside(area, map.daySpawn(), "daySpawn", issues);
        for (int index = 0; index < map.playerSlots().size(); index++) {
            PlayerSlot slot = map.playerSlots().get(index);
            if (slot == null) continue;
            requireInside(area, slot.house(), "playerSlots[" + index + "].house", issues);
            requireInside(area, slot.meetingSeat(), "playerSlots[" + index + "].meetingSeat", issues);
        }
        for (int index = 0; index < map.executionPositions().size(); index++) {
            requireInside(area, map.executionPositions().get(index), "executionPositions[" + index + "]", issues);
        }
        return new ValidationReport(issues);
    }

    private static void requireInside(CircularPlayArea area, PositionRegion region, String path, List<ValidationIssue> issues) {
        if (region != null && !area.contains(region.x(), region.z())) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_play_area", path, "Position lies outside the play area"));
        }
    }
}
