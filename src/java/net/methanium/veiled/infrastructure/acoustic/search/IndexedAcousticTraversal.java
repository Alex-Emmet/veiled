package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.Direction;

/** Detached portal states and published geometry. Safe to search without a live world. */
public final class IndexedAcousticTraversal {
    private final AcousticTopology topology;
    private final java.util.Set<Long> loadedChunks;
    private final Int2ObjectOpenHashMap<net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor> descriptors = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<PortalRuntimeState> portals = new Int2ObjectOpenHashMap<>();
    private final it.unimi.dsi.fastutil.ints.IntOpenHashSet penalized = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    public IndexedAcousticTraversal(AcousticTopology topology, PortalStateTracker states) {
        this(topology, states, null);
    }
    public IndexedAcousticTraversal(AcousticTopology topology, PortalStateTracker states, java.util.Set<Long> loadedChunks) {
        this.topology = topology;
        this.loadedChunks = loadedChunks == null ? null : java.util.Set.copyOf(loadedChunks);
        for (var portal : topology.portals()) {
            int index = topology.grid().index(portal.position());
            descriptors.put(index, portal);
            portals.put(index, states.stateAt(portal.position()));
            if (portal.kind() != PortalKind.TRAPDOOR) penalized.add(index);
        }
    }
    public AcousticMedium mediumAt(int index, AcousticMode mode) {
        return mediumAt(index, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
    }
    public AcousticMedium mediumAt(int index, AcousticMode mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        return policy(index, mode, profile).medium();
    }
    private net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy policy(int index, AcousticMode mode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        if (profile == net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER
                && loadedChunks != null && index >= 0 && !loadedChunks.contains(net.minecraft.world.level.ChunkPos.pack(
                    topology.grid().xAt(index) >> 4, topology.grid().zAt(index) >> 4)))
            return new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy(null, FaceMask.ALL, FaceMask.NONE, 0);
        return net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy.cell(topology, index,
            descriptors.get(index), portals.get(index), mode, profile);
    }
    public int traversalCost(int from, int to, Direction direction, AcousticMedium medium, AcousticMode mode) {
        return traversalCost(from, to, direction, medium, mode, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
    }
    public int traversalCost(int from, int to, Direction direction, AcousticMedium medium, AcousticMode mode,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        return net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy.edgeCost(
            policy(from, mode, profile), policy(to, mode, profile), direction, medium);
    }
}
