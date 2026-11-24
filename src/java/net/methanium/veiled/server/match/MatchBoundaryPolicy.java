package net.methanium.veiled.server.match;

import java.util.ArrayList;
import java.util.Optional;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.HorizontalRegion;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.VerticalPolicy;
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
        var volumes = new ArrayList<BoundaryVolume>();
        // Validation keeps houses and seats inside the play area, so GoTo phases keep the wall too
        if (WALLED_PHASES.contains(phase) && map.playArea() != null) {
            volumes.add(PlayerMovementPlan.mapVolume(map));
        }
        if (meetingLatched) volumes.add(meeting(map.meetingArea().horizontalRegion()));
        AcousticRoomId room = null;
        if (state != null && state.containmentActive()) {
            switch (state.assignment().constraint()) {
                case PositionConstraint.Region region ->
                    regionVolume(state.assignment().kind(), region.region(), halfWidth, map.boundaryContract()).ifPresent(volumes::add);
                case PositionConstraint.Horizontal horizontal -> { if (!meetingLatched) volumes.add(meeting(horizontal.region())); }
                case PositionConstraint.Room required -> room = required.room();
            }
        }
        return new PlayerMovementPlan(new BoundarySnapshot(volumes, map.boundaryContract()), room, state == null ? 0 : state.revision());
    }

    // Arrival and the collider share one body-fit contract. A region too small for a body keeps center containment.
    public static boolean insideRegion(PositionRegion region, AABB box, BoundaryGeometryContract contract) {
        if (Math.abs(box.minY - region.y()) > region.target().verticalTolerance()) return false;
        return regionVolume(PositionKind.MEETING_SEAT, region, halfWidth(box), contract)
            .map(volume -> BoundaryCompiler.forContract(contract).compile(volume).contains(ServerBoundaryCollision.body(box)))
            .orElseGet(() -> region.horizontalRegion().contains((box.minX + box.maxX) / 2, (box.minZ + box.maxZ) / 2));
    }

    public static boolean insideHorizontal(HorizontalRegion region, AABB box, BoundaryGeometryContract contract) {
        return BoundaryCompiler.forContract(contract).compile(meeting(region)).contains(ServerBoundaryCollision.body(box));
    }

    public static double halfWidth(AABB box) {
        return Math.max(box.maxX - box.minX, box.maxZ - box.minZ) / 2;
    }

    private static Optional<BoundaryVolume> regionVolume(PositionKind kind, PositionRegion region, double halfWidth,
            BoundaryGeometryContract contract) {
        boolean execution = kind == PositionKind.EXECUTION_SLOT;
        double tolerance = region.target().verticalTolerance();
        var volume = new BoundaryVolume(execution ? "execution" : "seat", execution ? BoundaryReason.EXECUTION : BoundaryReason.SEAT,
            new CircularPlayArea(region.x(), region.z(), region.radius()),
            new VerticalPolicy.RecoveryBand(region.y() - tolerance, region.y() + tolerance));
        var anchored = new BoundaryBox(region.x() - halfWidth, region.z() - halfWidth, region.x() + halfWidth, region.z() + halfWidth);
        return BoundaryCompiler.forContract(contract).compile(volume).contains(anchored) ? Optional.of(volume) : Optional.empty();
    }

    private static BoundaryVolume meeting(HorizontalRegion region) {
        return new BoundaryVolume("meeting", BoundaryReason.MEETING, new CircularPlayArea(region.x(), region.z(), region.radius()),
            new VerticalPolicy.Unbounded());
    }
}
