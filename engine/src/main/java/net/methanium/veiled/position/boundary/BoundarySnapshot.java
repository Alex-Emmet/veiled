package net.methanium.veiled.position.boundary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

// The enforced geometric restrictions of one channel. EMPTY is an authoritative unrestricted state.
public record BoundarySnapshot(List<BoundaryVolume> volumes, BoundaryGeometryContract contract) {
    public static final BoundarySnapshot EMPTY = new BoundarySnapshot(List.of(), BoundaryGeometryContract.V1);

    public BoundarySnapshot(List<BoundaryVolume> volumes) {
        this(volumes, BoundaryGeometryContract.V1);
    }

    public BoundarySnapshot {
        Objects.requireNonNull(volumes);
        Objects.requireNonNull(contract);
        if (contract.compilerVersion() == BoundaryLimits.COMPILER_VERSION && volumes.size() > BoundaryLimits.MAX_VOLUMES)
            throw new IllegalArgumentException("Too many boundary volumes");
        var ids = new HashSet<String>();
        for (BoundaryVolume volume : volumes) {
            Objects.requireNonNull(volume);
            if (!ids.add(volume.id()))
                throw new IllegalArgumentException("Duplicate boundary ID");
        }
        var ordered = new ArrayList<>(volumes);
        ordered.sort(Comparator.comparing(BoundaryVolume::id));
        volumes = List.copyOf(ordered);
    }
}
