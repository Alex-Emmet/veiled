package net.methanium.veiled.infrastructure.acoustic.search;

import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellSource;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateSnapshot;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

public final class IndexedAcousticTraversal {
    private final AcousticCellSource source;
    private final Set<Long> loadedChunks;
    private final PortalStateSnapshot portals;

    public IndexedAcousticTraversal(AcousticCellSource source, PortalStateTracker states) {
        this(source, states, null);
    }

    public IndexedAcousticTraversal(AcousticCellSource source, PortalStateTracker states, Set<Long> loadedChunks) {
        this.source = source;
        this.loadedChunks = loadedChunks == null ? null : net.methanium.veiled.infrastructure.acoustic.runtime.ChunkMembershipSnapshot.retain(loadedChunks);
        portals = states.snapshot();
    }

    public long portalRevision() { return portals.revision(); }

    public boolean contains(BlockPos pos) {
        return source.bounds().contains(pos.getX(), pos.getY(), pos.getZ());
    }

    AcousticDependencyReceipt receipt(AcousticDependencyReceipt.Builder dependencies) {
        return dependencies.finish(source);
    }

    boolean matches(AcousticCellSource geometry, java.util.Map<Long, Object> membership,
            java.util.Map<Long, net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState> states) {
        return source == geometry
            && membership.entrySet().stream().allMatch(entry -> entry.getValue() == membershipIdentity(entry.getKey()))
            && states.entrySet().stream().allMatch(entry -> entry.getValue().equals(portals.stateAt(entry.getKey())));
    }

    private Object membershipIdentity(long chunk) {
        if (loadedChunks instanceof net.methanium.veiled.infrastructure.acoustic.runtime.ChunkMembershipSnapshot snapshot) {
            var identity = snapshot.partitionIdentity(chunk);
            return identity == null ? Boolean.FALSE : identity;
        }
        return loaded(chunk) ? Boolean.TRUE : Boolean.FALSE;
    }

    private boolean loaded(long chunk) { return loadedChunks == null || loadedChunks.contains(chunk); }

    AcousticCellPolicy policy(BlockPos pos, AcousticMode mode, AcousticListeningProfile profile, boolean workerReads, AcousticDependencyReceipt.Builder dependencies) {
        long chunk = ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4);
        boolean loaded = loaded(chunk);
        dependencies.membership.put(chunk, membershipIdentity(chunk));
        if (!loaded) return AcousticCellPolicy.BLOCKED;
        var cell = workerReads ? source.sampleOnWorker(pos) : source.sampleAt(pos);
        return switch (cell) {
            case AcousticCellSource.Pending ignored -> throw new AcousticPagesPending();
            case AcousticCellSource.Ready ready -> {
                var state = ready.portal() == null ? null : portals.stateAt(pos.asLong());
                if (state != null) dependencies.portals.put(pos.asLong(), state);
                yield AcousticCellPolicy.cell(ready, state, mode, profile);
            }
        };
    }
}
