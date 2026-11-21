package net.methanium.veiled.server.spatial;

import java.util.Objects;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

// The complete authoritative plan: predicted geometry plus legacy room guards the wire snapshot cannot express.
public record PlayerMovementPlan(BoundarySnapshot snapshot, AcousticRoomId legacyRoom, long positionRevision) {
    public static final PlayerMovementPlan UNRESTRICTED = new PlayerMovementPlan(BoundarySnapshot.EMPTY, null, 0);
    public PlayerMovementPlan { Objects.requireNonNull(snapshot); }

    public static BoundaryVolume mapVolume(MapDefinition map) {
        var bounds = map.verticalBounds();
        return new BoundaryVolume("map", BoundaryReason.MAP, map.playArea(),
            new VerticalPolicy.RecoveryBand(bounds.minY(), bounds.maxY() + 1.0));
    }
}
