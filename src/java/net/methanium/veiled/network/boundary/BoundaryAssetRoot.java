package net.methanium.veiled.network.boundary;

import java.util.Objects;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.spatial.SpatialContextId;

public record BoundaryAssetRoot(SpatialContextId contextId, long contextSequence, long boundaryRevision,
        int transferFormat, int compilerVersion, String geometryDigest, String directoryDigest, long pageCount) {
    public static final int FORMAT = 3;

    public BoundaryAssetRoot {
        Objects.requireNonNull(contextId);
        requireDigest(geometryDigest);
        requireDigest(directoryDigest);
        if (contextSequence < 0 || boundaryRevision < 0 || transferFormat != FORMAT
                || compilerVersion != BoundaryGeometryContract.V2.compilerVersion() || pageCount <= 0)
            throw new IllegalArgumentException("Invalid indexed boundary root");
    }

    static void requireDigest(String digest) {
        if (digest == null || digest.length() != 64
                || !digest.chars().allMatch(c -> c >= '0' && c <= '9' || c >= 'a' && c <= 'f'))
            throw new IllegalArgumentException("Invalid boundary digest");
    }
}
