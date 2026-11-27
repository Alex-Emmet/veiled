package net.methanium.veiled.map.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

public final class MapGeometryValidator {
    public ValidationReport validate(MapDefinition map) {
        List<ValidationIssue> issues = new ArrayList<>();
        if (map == null || map.playArea() == null) return new ValidationReport(issues);
        PhysicalMapValidation.validate(map, issues);
        requireInside(map, map.daySpawn(), "daySpawn", issues);
        for (var location : map.spatial().locations()) {
            requireInside(map, location.target(), "spatial.locations[" + location.id() + "].target", issues);
        }
        for (var volume : map.spatial().triggerVolumes()) {
            String path = "spatial.triggerVolumes[" + volume.id() + "]";
            if (!containsVolume(map.playArea(), volume)) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_play_area", path));
            }
            if (map.verticalBounds() != null && (volume.minY() < map.verticalBounds().minY()
                    || volume.maxY() > map.verticalBounds().maxY() + 1.0)) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.outside_vertical_bounds", path));
            }
        }
        if (map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY) return new ValidationReport(issues);
        requireInside(map, map.meetingArea(), "meetingArea", issues);
        for (int index = 0; index < map.playerSlots().size(); index++) {
            PlayerSlot slot = map.playerSlots().get(index);
            if (slot == null) continue;
            requireInside(map, slot.house(), "playerSlots[" + index + "].house", issues);
            requireInside(map, slot.meetingSeat(), "playerSlots[" + index + "].meetingSeat", issues);
            var seat = slot.meetingSeat();
            var meeting = map.meetingArea();
            String seatPath = "playerSlots[" + index + "].meetingSeat";
            requireInsideMeetingArea(meeting, seat, seatPath, issues);
            if (meeting != null && seat != null && Math.abs(seat.y() - meeting.y()) > meeting.target().verticalTolerance()) {
                issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.position.seat_outside_meeting_height", seatPath));
            }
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

    private static boolean containsVolume(net.methanium.veiled.map.model.geometry.PlayArea area,
            net.methanium.veiled.map.spatial.TriggerVolume volume) {
        if (!area.contains(volume.minX(), volume.minZ()) || !area.contains(volume.maxX(), volume.minZ())
                || !area.contains(volume.maxX(), volume.maxZ()) || !area.contains(volume.minX(), volume.maxZ())) return false;
        // A concave orthogonal boundary can cross the rectangle even when all four corners are inside.
        if (area instanceof net.methanium.veiled.map.model.geometry.PolygonArea polygon) {
            for (int i = 0; i < polygon.vertices().size(); i++) {
                var a = polygon.vertices().get(i);
                var b = polygon.vertices().get((i + 1) % polygon.vertices().size());
                if (a.x() == b.x() && a.x() > volume.minX() && a.x() < volume.maxX()
                        && Math.max(a.y(), b.y()) > volume.minZ() && Math.min(a.y(), b.y()) < volume.maxZ()) return false;
                if (a.y() == b.y() && a.y() > volume.minZ() && a.y() < volume.maxZ()
                        && Math.max(a.x(), b.x()) > volume.minX() && Math.min(a.x(), b.x()) < volume.maxX()) return false;
            }
        }
        return true;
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
        var index = new PositionEnvelopeIndex(regions);
        var candidates = new java.util.BitSet(regions.size());
        for (int first = 0; first < regions.size(); first++) {
            PositionRegion a = regions.get(first);
            if (a == null) continue;
            candidates.clear();
            index.visit(a, candidates::set);
            for (int second = candidates.nextSetBit(first + 1); second >= 0; second = candidates.nextSetBit(second + 1)) {
                PositionRegion b = regions.get(second);
                if (overlaps(a, b)) {
                    List<String> arguments = List.of(Integer.toString(first + 1), Integer.toString(second + 1));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, code, path.apply(first), arguments));
                    issues.add(new ValidationIssue(IssueSeverity.WARNING, code, path.apply(second), arguments));
                }
            }
        }
    }

    private static void warnSeatExecutionOverlaps(MapDefinition map, List<ValidationIssue> issues) {
        var index = new PositionEnvelopeIndex(map.executionPositions());
        var candidates = new java.util.BitSet(map.executionPositions().size());
        for (int seatIndex = 0; seatIndex < map.playerSlots().size(); seatIndex++) {
            PlayerSlot slot = map.playerSlots().get(seatIndex);
            if (slot == null || slot.meetingSeat() == null) continue;
            candidates.clear();
            index.visit(slot.meetingSeat(), candidates::set);
            for (int executionIndex = candidates.nextSetBit(0); executionIndex >= 0; executionIndex = candidates.nextSetBit(executionIndex + 1)) {
                PositionRegion execution = map.executionPositions().get(executionIndex);
                if (overlaps(slot.meetingSeat(), execution)) {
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
