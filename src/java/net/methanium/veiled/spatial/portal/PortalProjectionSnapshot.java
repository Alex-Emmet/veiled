package net.methanium.veiled.spatial.portal;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload;
import net.minecraft.resources.Identifier;

public record PortalProjectionSnapshot(UUID matchId, Identifier dimension, MatchPhase phase, boolean nightLocked,
        boolean administratorBypass, List<PortalInteractionSnapshotPayload.DoorInteractionRule> doors) {
    public PortalProjectionSnapshot {
        Objects.requireNonNull(matchId);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(phase);
        doors = List.copyOf(doors);
        var positions = new java.util.HashSet<net.minecraft.core.BlockPos>();
        for (var door : doors) if (!positions.add(door.lowerPosition())) throw new IllegalArgumentException("Duplicate portal geometry key");
    }

    public static PortalProjectionSnapshot capture(PortalInteractionSnapshotPayload snapshot) {
        return new PortalProjectionSnapshot(snapshot.matchId(), snapshot.dimension(), snapshot.phase(), snapshot.nightLocked(),
            snapshot.administratorBypass(), snapshot.doors());
    }

    public PortalInteractionSnapshotPayload legacy(long revision) {
        return new PortalInteractionSnapshotPayload(matchId, dimension, revision, phase, nightLocked, administratorBypass, doors);
    }
}
