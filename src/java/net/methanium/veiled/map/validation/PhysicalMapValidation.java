package net.methanium.veiled.map.validation;

import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.boundary.BoundaryGeometryTransfer;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.position.boundary.MovementBoundaryComposition;
import net.methanium.veiled.position.boundary.VerticalPolicy;

final class PhysicalMapValidation {
    private static final double PLAYER_HALF_WIDTH = 0.3;

    private PhysicalMapValidation() {}

    static void validate(MapDefinition map, List<ValidationIssue> issues) {
        if (map.boundaryContract().equals(BoundaryGeometryContract.V2) && map.playArea() instanceof PolygonArea polygon
                && polygon.vertices().size() > BoundaryGeometryTransfer.MAX_AUTHORED_POLYGON_VERTICES) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.boundary.transport_limit", "playArea",
                List.of(Integer.toString(polygon.vertices().size()),
                    Integer.toString(BoundaryGeometryTransfer.MAX_AUTHORED_POLYGON_VERTICES))));
            return;
        }
        var bounds = map.verticalBounds();
        var area = bounds == null
            ? new BoundaryVolume("map", BoundaryReason.MAP, map.playArea(), new VerticalPolicy.Unbounded())
            : MovementBoundaryComposition.mapVolume(map.playArea(), bounds.minY(), bounds.maxY());
        var meeting = map.meetingArea();
        var contract = map.boundaryContract();
        check(contract, issues, "playArea", area, null, null, null);
        check(contract, issues, "daySpawn", area, null, null, map.daySpawn());
        if (meeting == null) return;

        check(contract, issues, "meetingArea", area, meeting, null, meeting);
        for (int i = 0; i < map.playerSlots().size(); i++) {
            var slot = map.playerSlots().get(i);
            if (slot == null) continue;
            check(contract, issues, "playerSlots[" + i + "].house", area, null, null, slot.house());
            check(contract, issues, "playerSlots[" + i + "].meetingSeat", area, meeting,
                PositionKind.MEETING_SEAT, slot.meetingSeat());
        }
        for (int i = 0; i < map.executionPositions().size(); i++) {
            check(contract, issues, "executionPositions[" + i + "]", area, meeting,
                PositionKind.EXECUTION_SLOT, map.executionPositions().get(i));
        }
    }

    private static void check(BoundaryGeometryContract contract, List<ValidationIssue> issues, String path,
            BoundaryVolume area, PositionRegion meeting, PositionKind localKind, PositionRegion region) {
        final CompiledMovementPlan plan;
        try {
            var position = localKind == null || region == null ? null
                : new PositionState(0, PositionAssignments.containAfterArrival(localKind, region), null, true);
            var snapshot = MovementBoundaryComposition.compose(area, meeting, position, true, meeting != null,
                PLAYER_HALF_WIDTH, contract);
            plan = BoundaryCompiler.compileSnapshot(snapshot);
        } catch (IllegalArgumentException rejected) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.boundary.compile", path));
            return;
        }
        if (region == null) return;
        try {
            plan.requirePlacement(new BoundaryBox(region.x() - PLAYER_HALF_WIDTH, region.z() - PLAYER_HALF_WIDTH,
                region.x() + PLAYER_HALF_WIDTH, region.z() + PLAYER_HALF_WIDTH));
        } catch (IllegalArgumentException rejected) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "map.boundary.clearance", path));
        }
    }
}
