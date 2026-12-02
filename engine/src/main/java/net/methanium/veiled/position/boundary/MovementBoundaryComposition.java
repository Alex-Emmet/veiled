package net.methanium.veiled.position.boundary;

import java.util.ArrayList;
import java.util.Optional;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.HorizontalRegion;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionState;

public final class MovementBoundaryComposition {
    private MovementBoundaryComposition() {}

    public static BoundarySnapshot compose(BoundaryVolume mapVolume, PositionRegion meetingRegion, PositionState position,
            boolean mapWallEnabled, boolean meetingLatched, double halfWidth, BoundaryGeometryContract contract) {
        var volumes = new ArrayList<BoundaryVolume>();
        if (mapWallEnabled && mapVolume != null) volumes.add(mapVolume);
        if (meetingLatched) volumes.add(meetingVolume(meetingRegion.horizontalRegion()));

        if (position != null && position.containmentActive()) {
            switch (position.assignment().constraint()) {
                case PositionConstraint.Region local ->
                    regionVolume(position.assignment().kind(), local.region(), halfWidth, contract).ifPresent(volumes::add);
                case PositionConstraint.Horizontal horizontal -> {
                    if (!meetingLatched) volumes.add(meetingVolume(horizontal.region()));
                }
                case PositionConstraint.Room ignored -> {}
            }
        }
        return new BoundarySnapshot(volumes, contract);
    }

    public static BoundaryVolume mapVolume(PlayArea area, int minY, int maxY) {
        return new BoundaryVolume("map", BoundaryReason.MAP, area,
            new VerticalPolicy.RecoveryBand(minY, maxY + 1.0));
    }

    public static BoundaryVolume meetingVolume(HorizontalRegion region) {
        return new BoundaryVolume("meeting", BoundaryReason.MEETING, new CircularPlayArea(region.x(), region.z(), region.radius()),
            new VerticalPolicy.Unbounded());
    }

    public static Optional<BoundaryVolume> regionVolume(PositionKind kind, PositionRegion region, double halfWidth,
            BoundaryGeometryContract contract) {
        boolean execution = kind == PositionKind.EXECUTION_SLOT;
        double tolerance = region.target().verticalTolerance();
        var volume = new BoundaryVolume(execution ? "execution" : "seat", execution ? BoundaryReason.EXECUTION : BoundaryReason.SEAT,
            new CircularPlayArea(region.x(), region.z(), region.radius()),
            new VerticalPolicy.RecoveryBand(region.y() - tolerance, region.y() + tolerance));
        var anchored = new BoundaryBox(region.x() - halfWidth, region.z() - halfWidth, region.x() + halfWidth, region.z() + halfWidth);
        return BoundaryCompiler.forContract(contract).compile(volume).contains(anchored) ? Optional.of(volume) : Optional.empty();
    }
}
