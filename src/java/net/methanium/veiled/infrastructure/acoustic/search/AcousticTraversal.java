package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticTraversal {
    private final AcousticTopology topology;
    private final PortalStateTracker portals;
    private final java.util.Set<Long> loadedChunks;

    public AcousticTraversal(AcousticTopology topology, PortalStateTracker portals) {
        this(topology, portals, null);
    }

    public AcousticTraversal(AcousticTopology topology, PortalStateTracker portals, java.util.Set<Long> loadedChunks) {
        this.topology = topology;
        this.portals = portals;
        this.loadedChunks = loadedChunks == null ? null : java.util.Set.copyOf(loadedChunks);
    }

    private net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy policy(BlockPos pos, AcousticMode mode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        if (profile == net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER
                && loadedChunks != null && !loadedChunks.contains(net.minecraft.world.level.ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4)))
            return new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy(null, FaceMask.ALL, FaceMask.NONE, 0);
        var portal = topology.portalAt(pos);
        var state = portal == null ? null : portals.stateAt(pos);
        return net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy.cell(topology, topology.grid().index(pos),
            portal, state, mode, profile);
    }
    public AcousticMedium mediumAt(BlockPos pos, AcousticMode mode) {
        return mediumAt(pos, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
    }
    public AcousticMedium mediumAt(BlockPos pos, AcousticMode mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        return policy(pos, mode, profile).medium();
    }
    public FaceMask blockedFaces(BlockPos pos, AcousticMode mode) {
        return policy(pos, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT).impassableFaces();
    }
    public int traversalCost(BlockPos from, BlockPos to, Direction direction, AcousticMedium medium, AcousticMode mode) {
        return traversalCost(from, to, direction, medium, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
    }
    public int traversalCost(BlockPos from, BlockPos to, Direction direction, AcousticMedium medium, AcousticMode mode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        return net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy.edgeCost(
            policy(from, mode, profile), policy(to, mode, profile), direction, medium);
    }
}
