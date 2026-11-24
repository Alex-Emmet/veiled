package net.methanium.veiled.map.validation;

import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.network.boundary.BoundaryGeometryTransfer;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.boundary.*;

final class PhysicalMapValidation {
    private PhysicalMapValidation() {}

    static void validate(MapDefinition map, List<ValidationIssue> issues) {
        if (map.boundaryContract().equals(BoundaryGeometryContract.V2) && map.playArea() instanceof PolygonArea polygon
                && polygon.vertices().size() * (2L * Double.BYTES) > BoundaryGeometryTransfer.MAX_BYTES - 1024) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.boundary.compile", "playArea"));
            return;
        }
        var area = volume("map", BoundaryReason.MAP, map.playArea());
        check(map.boundaryContract(), issues, "playArea", List.of(area), null);
        check(map.boundaryContract(), issues, "daySpawn", List.of(area), map.daySpawn());
        var meeting = map.meetingArea();
        if (meeting == null) return;
        var envelope = circle("meeting", BoundaryReason.MEETING, meeting);
        check(map.boundaryContract(), issues, "meetingArea", List.of(area, envelope), meeting);
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var slot = map.playerSlots().get(i);
            if (slot == null) continue;
            check(map.boundaryContract(), issues, "playerSlots[" + i + "].house", List.of(area), slot.house());
            // Seats too small for a body keep center containment at runtime, so only the envelope must fit the body
            check(map.boundaryContract(), issues, "playerSlots[" + i + "].meetingSeat", List.of(envelope), slot.meetingSeat());
        }
        for (int i = 0; i < map.executionPositions().size(); i++)
            check(map.boundaryContract(), issues, "executionPositions[" + i + "]", List.of(envelope), map.executionPositions().get(i));
    }

    private static BoundaryVolume circle(String id, BoundaryReason reason, PositionRegion region) {
        return volume(id, reason, new CircularPlayArea(region.x(), region.z(), region.radius()));
    }

    private static BoundaryVolume volume(String id, BoundaryReason reason, PlayArea shape) {
        return new BoundaryVolume(id, reason, shape, new VerticalPolicy.Unbounded());
    }

    private static void check(BoundaryGeometryContract contract, List<ValidationIssue> issues, String path, List<BoundaryVolume> volumes, PositionRegion region) {
        final CompiledMovementPlan plan;
        try {
            plan = BoundaryCompiler.compileSnapshot(new BoundarySnapshot(volumes, contract));
        } catch (IllegalArgumentException rejected) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.boundary.compile", path));
            return;
        }
        if (region == null) return;
        try {
            plan.requirePlacement(new BoundaryBox(region.x() - .3, region.z() - .3, region.x() + .3, region.z() + .3));
        } catch (IllegalArgumentException rejected) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.boundary.clearance", path));
        }
    }
}
