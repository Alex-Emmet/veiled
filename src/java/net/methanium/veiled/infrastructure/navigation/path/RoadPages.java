package net.methanium.veiled.infrastructure.navigation.path;

import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;

import java.io.IOException;
import java.util.Set;

final class RoadPages {
    static final int REQUEST_BATCH_SIZE = 4;

    private RoadPages() {}

    static PathGraphAccess.Asset.Available<RoadIndex.Page> acquire(PathGraphAccess assets, RoadAssetKey key, Runnable checkpoint)
            throws IOException {
        return switch (assets.page(key, checkpoint)) {
            case PathGraphAccess.Asset.Available<RoadIndex.Page> lease -> lease;
            case PathGraphAccess.Asset.Missing ignored -> null;
            case PathGraphAccess.Asset.Failed(var failure) -> throw new IOException("Road page failed: " + key, failure);
        };
    }

    static void requestIfMissing(PathGraphAccess assets, Set<PathAssetKey> requests, PathAssetKey key, Runnable checkpoint) {
        if (requests.contains(key)) return;

        PathGraphAccess.Asset<?> asset = key instanceof RoadAssetKey road ? assets.page(road, checkpoint) : assets.chunk(key, checkpoint);
        switch (asset) {
            case PathGraphAccess.Asset.Available<?> lease -> lease.close();
            case PathGraphAccess.Asset.Missing<?> ignored -> requests.add(key);
            case PathGraphAccess.Asset.Failed<?> ignored -> {}
        }
    }
}
