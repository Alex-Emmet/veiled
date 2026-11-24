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
        this.loadedChunks = loadedChunks == null ? null : Set.copyOf(loadedChunks);
        portals = states.snapshot();
    }

    public long portalRevision() { return portals.revision(); }

    public boolean contains(BlockPos pos) {
        return source.bounds().contains(pos.getX(), pos.getY(), pos.getZ());
    }

    AcousticCellPolicy policy(BlockPos pos, AcousticMode mode, AcousticListeningProfile profile, boolean workerReads) {
        if (profile == AcousticListeningProfile.OBSERVER && loadedChunks != null
                && !loadedChunks.contains(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4))) return AcousticCellPolicy.BLOCKED;
        var cell = workerReads ? source.sampleOnWorker(pos) : source.sampleAt(pos);
        return switch (cell) {
            case AcousticCellSource.Pending ignored -> throw new AcousticPagesPending();
            case AcousticCellSource.Ready ready -> AcousticCellPolicy.cell(ready,
                ready.portal() == null ? null : portals.stateAt(pos.asLong()), mode, profile);
        };
    }
}
