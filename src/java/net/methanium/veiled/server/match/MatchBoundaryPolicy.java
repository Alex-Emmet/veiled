package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.HorizontalRegion;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.MovementBoundaryComposition;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.world.phys.AABB;

// Composes a participant's plan from map policy, the latched meeting envelope, active local containment and room guards.
public final class MatchBoundaryPolicy {
    private static final java.util.Set<MatchPhase> WALLED_PHASES = java.util.EnumSet.of(MatchPhase.FREE_DAY, MatchPhase.MEETING, MatchPhase.RETURN_HOME);

    private MatchBoundaryPolicy() {}

    public static PlayerMovementPlan plan(MatchPhase phase, MapDefinition map, PositionState state, boolean meetingLatched,
            double halfWidth) {
        boolean wallEnabled = WALLED_PHASES.contains(phase);
        var mapVolume = wallEnabled && map.playArea() != null ? PlayerMovementPlan.mapVolume(map) : null;
        var snapshot = MovementBoundaryComposition.compose(mapVolume, map.meetingArea(), state,
            wallEnabled, meetingLatched, halfWidth, map.boundaryContract());
        AcousticRoomId room = state != null && state.containmentActive()
            && state.assignment().constraint() instanceof PositionConstraint.Room required ? required.room() : null;
        return new PlayerMovementPlan(snapshot, room, state == null ? 0 : state.revision());
    }

    // Arrival and the collider share one body-fit contract. A region too small for a body keeps center containment.
    public static boolean insideRegion(PositionRegion region, AABB box, BoundaryGeometryContract contract) {
        if (Math.abs(box.minY - region.y()) > region.target().verticalTolerance()) return false;
        return MovementBoundaryComposition.regionVolume(PositionKind.MEETING_SEAT, region, halfWidth(box), contract)
            .map(volume -> BoundaryCompiler.forContract(contract).compile(volume).contains(ServerBoundaryCollision.body(box)))
            .orElseGet(() -> region.horizontalRegion().contains((box.minX + box.maxX) / 2, (box.minZ + box.maxZ) / 2));
    }

    public static boolean insideHorizontal(HorizontalRegion region, AABB box, BoundaryGeometryContract contract) {
        return BoundaryCompiler.forContract(contract).compile(MovementBoundaryComposition.meetingVolume(region))
            .contains(ServerBoundaryCollision.body(box));
    }

    public static double halfWidth(AABB box) {
        return Math.max(box.maxX - box.minX, box.maxZ - box.minZ) / 2;
    }
}
