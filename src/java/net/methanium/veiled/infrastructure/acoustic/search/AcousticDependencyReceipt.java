package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellSource;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;

public final class AcousticDependencyReceipt {
    private final AcousticCellSource geometry;
    private final Map<Long, Object> membership;
    private final Map<Long, PortalRuntimeState> portals;

    private AcousticDependencyReceipt(AcousticCellSource geometry, Map<Long, Object> membership,
            Map<Long, PortalRuntimeState> portals) {
        this.geometry = geometry;
        this.membership = Map.copyOf(membership);
        this.portals = Map.copyOf(portals);
    }

    public boolean current(IndexedAcousticTraversal traversal) {
        return traversal.matches(geometry, membership, portals);
    }

    public boolean touchesChunk(long chunk) { return membership.containsKey(chunk); }

    public long estimatedBytes() { return 96L + 48L * membership.size() + 64L * portals.size(); }

    static final class Builder {
        final Map<Long, Object> membership = new HashMap<>();
        final Map<Long, PortalRuntimeState> portals = new HashMap<>();

        AcousticDependencyReceipt finish(AcousticCellSource geometry) {
            return new AcousticDependencyReceipt(geometry, membership, portals);
        }
    }
}
