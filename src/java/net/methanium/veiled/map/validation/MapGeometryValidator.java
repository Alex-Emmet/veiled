package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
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
        requireInside(area, map.meetingArea(), "meetingArea", issues);
        for (int index = 0; index < map.playerSlots().size(); index++) {
            PlayerSlot slot = map.playerSlots().get(index);
            if (slot == null) continue;
            requireInside(area, slot.house(), "playerSlots[" + index + "].house", issues);
            requireInside(area, slot.meetingSeat(), "playerSlots[" + index + "].meetingSeat", issues);
            requireInsideMeetingArea(map.meetingArea(), slot.meetingSeat(),
                "playerSlots[" + index + "].meetingSeat", issues);
        }
        warnOverlaps(map.playerSlots().stream().map(slot -> slot == null ? null : slot.meetingSeat()).toList(),
            index -> "playerSlots[" + index + "].meetingSeat", "Meeting seat", issues);
        for (int index = 0; index < map.executionPositions().size(); index++) {
            requireInside(area, map.executionPositions().get(index), "executionPositions[" + index + "]", issues);
            requireInsideMeetingArea(map.meetingArea(), map.executionPositions().get(index),
                "executionPositions[" + index + "]", issues);
        }
        warnOverlaps(map.executionPositions(), index -> "executionPositions[" + index + "]", "Execution position", issues);
        warnSeatExecutionOverlaps(map, issues);
        return new ValidationReport(issues);
    }

    private static void requireInside(CircularPlayArea area, PositionRegion region, String path, List<ValidationIssue> issues) {
        if (region != null && !area.contains(region)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_play_area", path, "Position region extends outside the play area"));
        }
    }

    private static void requireInsideMeetingArea(PositionRegion area, PositionRegion region, String path,
            List<ValidationIssue> issues) {
        if (area == null || region == null) return;
        if (!area.horizontalRegion().contains(region.horizontalRegion())) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_meeting_area", path,
                "Position region extends outside the meeting area"));
        }
    }

    private static void warnOverlaps(List<PositionRegion> regions, IntFunction<String> path,
            String description, List<ValidationIssue> issues) {
        for (int first = 0; first < regions.size(); first++) {
            PositionRegion a = regions.get(first);
            if (a == null) continue;
            for (int second = first + 1; second < regions.size(); second++) {
                PositionRegion b = regions.get(second);
                if (b != null && overlaps(a, b)) {
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.overlap", path.apply(first),
                        description + " " + first + " overlaps " + second));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.overlap", path.apply(second),
                        description + " " + second + " overlaps " + first));
                }
            }
        }
    }

    private static void warnSeatExecutionOverlaps(MapDefinition map, List<ValidationIssue> issues) {
        for (int seatIndex = 0; seatIndex < map.playerSlots().size(); seatIndex++) {
            PlayerSlot slot = map.playerSlots().get(seatIndex);
            if (slot == null || slot.meetingSeat() == null) continue;
            for (int executionIndex = 0; executionIndex < map.executionPositions().size(); executionIndex++) {
                PositionRegion execution = map.executionPositions().get(executionIndex);
                if (execution != null && overlaps(slot.meetingSeat(), execution)) {
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.overlap",
                        "playerSlots[" + seatIndex + "].meetingSeat", "Meeting seat " + seatIndex
                            + " overlaps execution position " + executionIndex));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.overlap",
                        "executionPositions[" + executionIndex + "]", "Execution position " + executionIndex
                            + " overlaps meeting seat " + seatIndex));
                }
            }
        }
    }

    private static boolean overlaps(PositionRegion a, PositionRegion b) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        double radii = a.radius() + b.radius();
        return Math.abs(a.y() - b.y()) < a.target().verticalTolerance() + b.target().verticalTolerance()
            && dx * dx + dz * dz < radii * radii;
    }
}
