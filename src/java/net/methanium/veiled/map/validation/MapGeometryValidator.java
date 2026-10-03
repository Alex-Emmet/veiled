package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;

public final class MapGeometryValidator {
    public ValidationReport validate(MapDefinition map) {
        List<ValidationIssue> issues = new ArrayList<>();
        if (map == null || map.playArea() == null) return new ValidationReport(issues);
        requireInside(map, map.daySpawn(), "daySpawn", issues);
        requireInside(map, map.meetingArea(), "meetingArea", issues);
        for (int index = 0; index < map.playerSlots().size(); index++) {
            PlayerSlot slot = map.playerSlots().get(index);
            if (slot == null) continue;
            requireInside(map, slot.house(), "playerSlots[" + index + "].house", issues);
            requireInside(map, slot.meetingSeat(), "playerSlots[" + index + "].meetingSeat", issues);
            requireInsideMeetingArea(map.meetingArea(), slot.meetingSeat(),
                "playerSlots[" + index + "].meetingSeat", issues);
        }
        warnOverlaps(map.playerSlots().stream().map(slot -> slot == null ? null : slot.meetingSeat()).toList(),
            index -> "playerSlots[" + index + "].meetingSeat", "map.position.meeting_seat_overlap", issues);
        for (int index = 0; index < map.executionPositions().size(); index++) {
            requireInside(map, map.executionPositions().get(index), "executionPositions[" + index + "]", issues);
            requireInsideMeetingArea(map.meetingArea(), map.executionPositions().get(index),
                "executionPositions[" + index + "]", issues);
        }
        warnOverlaps(map.executionPositions(), index -> "executionPositions[" + index + "]", "map.position.execution_overlap", issues);
        warnSeatExecutionOverlaps(map, issues);
        return new ValidationReport(issues);
    }

    private static void requireInside(MapDefinition map, PositionRegion region, String path, List<ValidationIssue> issues) {
        if (region != null && !map.playArea().contains(region)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_play_area", path));
        }
        if (region != null && map.verticalBounds() != null && !map.verticalBounds().contains(region)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_vertical_bounds", path));
        }
    }

    private static void requireInsideMeetingArea(PositionRegion area, PositionRegion region, String path,
            List<ValidationIssue> issues) {
        if (area == null || region == null) return;
        if (!area.horizontalRegion().contains(region.horizontalRegion())) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_meeting_area", path));
        }
    }

    private static void warnOverlaps(List<PositionRegion> regions, IntFunction<String> path,
            String code, List<ValidationIssue> issues) {
        for (int first = 0; first < regions.size(); first++) {
            PositionRegion a = regions.get(first);
            if (a == null) continue;
            for (int second = first + 1; second < regions.size(); second++) {
                PositionRegion b = regions.get(second);
                if (b != null && overlaps(a, b)) {
                    List<String> arguments = List.of(Integer.toString(first + 1), Integer.toString(second + 1));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, code, path.apply(first), arguments));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, code, path.apply(second), arguments));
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
                    List<String> arguments = List.of(Integer.toString(seatIndex + 1), Integer.toString(executionIndex + 1));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.seat_execution_overlap",
                        "playerSlots[" + seatIndex + "].meetingSeat", arguments));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.seat_execution_overlap",
                        "executionPositions[" + executionIndex + "]", arguments));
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
