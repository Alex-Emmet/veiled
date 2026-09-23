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
        requireInside(area, map.waitingSpawn(), "waitingSpawn", issues);
        requireInside(area, map.daySpawn(), "daySpawn", issues);
        for (int index = 0; index < map.playerSlots().size(); index++) {
            PlayerSlot slot = map.playerSlots().get(index);
            if (slot == null) continue;
            requireInside(area, slot.house(), "playerSlots[" + index + "].house", issues);
            requireInside(area, slot.meetingSeat(), "playerSlots[" + index + "].meetingSeat", issues);
        }
        warnDuplicateCenters(map.playerSlots().stream().filter(java.util.Objects::nonNull)
            .map(PlayerSlot::meetingSeat).toList(), "playerSlots.meetingSeat", issues);
        for (int index = 0; index < map.executionPositions().size(); index++) {
            requireInside(area, map.executionPositions().get(index), "executionPositions[" + index + "]", issues);
        }
        warnDuplicateCenters(map.executionPositions(), "executionPositions", issues);
        return new ValidationReport(issues);
    }

    private static void requireInside(CircularPlayArea area, PositionRegion region, String path, List<ValidationIssue> issues) {
        if (region != null && !area.contains(region)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_play_area", path, "Position region extends outside the play area"));
        }
    }

    private static void warnDuplicateCenters(List<PositionRegion> regions, String path, List<ValidationIssue> issues) {
        for (int first = 0; first < regions.size(); first++) {
            PositionRegion a = regions.get(first);
            if (a == null) continue;
            for (int second = first + 1; second < regions.size(); second++) {
                PositionRegion b = regions.get(second);
                if (b != null && Double.compare(a.x(), b.x()) == 0
                    && Double.compare(a.y(), b.y()) == 0 && Double.compare(a.z(), b.z()) == 0) {
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.duplicate", path,
                        "Positions " + first + " and " + second + " share a centre"));
                }
            }
        }
    }
}
