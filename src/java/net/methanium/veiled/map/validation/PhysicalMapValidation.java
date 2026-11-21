package net.methanium.veiled.map.validation;

import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.boundary.*;

final class PhysicalMapValidation {
    private static final BoundaryCompiler COMPILER = new BoundaryCompiler();

    private PhysicalMapValidation() {}

    static void validate(MapDefinition map, List<ValidationIssue> issues) {
        var area = volume("map", BoundaryReason.MAP, map.playArea());
        check(issues, "playArea", List.of(area), null);
        check(issues, "daySpawn", List.of(area), map.daySpawn());
        var meeting = map.meetingArea();
        if (meeting == null) return;
        var envelope = circle("meeting", BoundaryReason.MEETING, meeting);
        check(issues, "meetingArea", List.of(area, envelope), meeting);
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var slot = map.playerSlots().get(i);
            if (slot == null) continue;
            check(issues, "playerSlots[" + i + "].house", List.of(area), slot.house());
            // Seats too small for a body keep center containment at runtime, so only the envelope must fit the body
            check(issues, "playerSlots[" + i + "].meetingSeat", List.of(envelope), slot.meetingSeat());
        }
        for (int i = 0; i < map.executionPositions().size(); i++)
            check(issues, "executionPositions[" + i + "]", List.of(envelope), map.executionPositions().get(i));
    }

    private static BoundaryVolume circle(String id, BoundaryReason reason, PositionRegion region) {
        return volume(id, reason, new CircularPlayArea(region.x(), region.z(), region.radius()));
    }

    private static BoundaryVolume volume(String id, BoundaryReason reason, PlayArea shape) {
        return new BoundaryVolume(id, reason, shape, new VerticalPolicy.Unbounded());
    }

    private static void check(List<ValidationIssue> issues, String path, List<BoundaryVolume> volumes, PositionRegion region) {
        final CompiledMovementPlan plan;
        try {
            plan = COMPILER.compile(volumes);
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
