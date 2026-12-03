package net.methanium.veiled.spatial.portal;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload;
import net.minecraft.resources.Identifier;

public record PortalProjectionSnapshot(UUID matchId, Identifier dimension, MatchPhase phase, boolean nightLocked,
        boolean administratorBypass, PortalProjectionHeader.Bounds coverage, List<PortalInteractionRule> doors) {
    public PortalProjectionSnapshot(UUID matchId, Identifier dimension, MatchPhase phase, boolean nightLocked,
            boolean administratorBypass, List<PortalInteractionRule> doors) {
        this(matchId, dimension, phase, nightLocked, administratorBypass, null, doors);
    }

    public PortalProjectionSnapshot {
        Objects.requireNonNull(matchId);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(phase);
        doors = List.copyOf(doors);
        var positions = new java.util.HashSet<net.minecraft.core.BlockPos>();
        if (coverage != null && coverage.pages() > PortalProjectionHeader.MAX_WINDOW_PAGES)
            throw new IllegalArgumentException("Portal window exceeds the page allowance");
        for (var door : doors) {
            if (!positions.add(door.lowerPosition())) throw new IllegalArgumentException("Duplicate portal geometry key");
            if (coverage != null && !coverage.contains(PortalProjectionHeader.Address.containing(door.lowerPosition())))
                throw new IllegalArgumentException("Portal geometry is outside its window");
        }
    }

    public static PortalProjectionSnapshot capture(PortalInteractionSnapshotPayload snapshot) {
        return new PortalProjectionSnapshot(snapshot.matchId(), snapshot.dimension(), snapshot.phase(), snapshot.nightLocked(),
            snapshot.administratorBypass(), snapshot.doors());
    }

    public PortalInteractionSnapshotPayload legacy(long revision) {
        if (coverage != null) throw new IllegalStateException("A local window cannot replace a complete portal snapshot");
        return new PortalInteractionSnapshotPayload(matchId, dimension, revision, phase, nightLocked, administratorBypass, doors);
    }
}
