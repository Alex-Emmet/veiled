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
        warnOverlaps(map.playerSlots().stream().filter(java.util.Objects::nonNull)
            .map(PlayerSlot::meetingSeat).toList(), "playerSlots.meetingSeat", issues);
        for (int index = 0; index < map.executionPositions().size(); index++) {
            requireInside(area, map.executionPositions().get(index), "executionPositions[" + index + "]", issues);
        }
        warnOverlaps(map.executionPositions(), "executionPositions", issues);
        validateSeatOrder(map, issues);
        return new ValidationReport(issues);
    }

    private static void validateSeatOrder(MapDefinition map, List<ValidationIssue> issues) {
        if (map.playerSlots().size() < 2 || map.executionPositions().isEmpty()) return;
        List<PositionRegion> seats = map.playerSlots().stream()
            .map(slot -> slot == null ? null : slot.meetingSeat()).toList();
        if (seats.stream().anyMatch(java.util.Objects::isNull)) return;
        if (map.executionPositions().stream().anyMatch(java.util.Objects::isNull)) return;
        double centerX = seats.stream().mapToDouble(PositionRegion::x).average().orElseThrow();
        double centerZ = seats.stream().mapToDouble(PositionRegion::z).average().orElseThrow();
        double executionX = map.executionPositions().stream().mapToDouble(PositionRegion::x).average().orElseThrow();
        double executionZ = map.executionPositions().stream().mapToDouble(PositionRegion::z).average().orElseThrow();
        double blockDx = executionX - centerX;
        double blockDz = executionZ - centerZ;
        if (blockDx * blockDx + blockDz * blockDz < 1.0e-8) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.seat_order.execution_direction",
                "executionPositions", "Execution positions do not define a direction from the meeting-seat centre"));
            return;
        }
        double blockHeading = Math.atan2(blockDx, -blockDz);
        double previous = -1.0;
        for (int index = 0; index < seats.size(); index++) {
            PositionRegion seat = seats.get(index);
            double relative = normalizeAngle(Math.atan2(seat.x() - centerX, -(seat.z() - centerZ)) - blockHeading);
            if (relative <= previous + 1.0e-6) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.seat_order.not_clockwise",
                    "playerSlots[" + index + "].meetingSeat", "Player slots must be ordered clockwise from the execution area"));
                return;
            }
            previous = relative;
        }
    }

    private static double normalizeAngle(double angle) {
        double full = Math.PI * 2.0;
        angle %= full;
        return angle < 0.0 ? angle + full : angle;
    }

    private static void requireInside(CircularPlayArea area, PositionRegion region, String path, List<ValidationIssue> issues) {
        if (region != null && !area.contains(region)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_play_area", path, "Position region extends outside the play area"));
        }
    }

    private static void warnOverlaps(List<PositionRegion> regions, String path, List<ValidationIssue> issues) {
        for (int first = 0; first < regions.size(); first++) {
            PositionRegion a = regions.get(first);
            if (a == null) continue;
            for (int second = first + 1; second < regions.size(); second++) {
                PositionRegion b = regions.get(second);
                if (b != null) {
                    double dx = a.x() - b.x();
                    double dy = a.y() - b.y();
                    double dz = a.z() - b.z();
                    double radii = a.radius() + b.radius();
                    if (dx * dx + dy * dy + dz * dz < radii * radii) {
                        issues.add(new ValidationIssue(IssueSeverity.WARNING, "map.position.overlap", path,
                            "Positions " + first + " and " + second + " have overlapping regions"));
                    }
                }
            }
        }
    }
}
