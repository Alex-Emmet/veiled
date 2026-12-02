package net.methanium.veiled.server.spatial;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.MovementBoundaryComposition;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

// The complete authoritative plan: predicted geometry plus legacy room guards the wire snapshot cannot express.
public record PlayerMovementPlan(BoundarySnapshot snapshot, AcousticRoomId legacyRoom, long positionRevision) {
    public static final PlayerMovementPlan UNRESTRICTED = new PlayerMovementPlan(BoundarySnapshot.EMPTY, null, 0);
    public PlayerMovementPlan { Objects.requireNonNull(snapshot); }

    public static PlayerMovementPlan mapOnly(MapDefinition map) {
        return new PlayerMovementPlan(new BoundarySnapshot(List.of(mapVolume(map)), map.boundaryContract()), null, 0);
    }

    public static BoundaryVolume mapVolume(MapDefinition map) {
        var bounds = map.verticalBounds();
        return MovementBoundaryComposition.mapVolume(map.playArea(), bounds.minY(), bounds.maxY());
    }
}
