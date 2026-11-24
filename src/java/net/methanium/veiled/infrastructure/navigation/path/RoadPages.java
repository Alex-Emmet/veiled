package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;

final class RoadPages {
    private RoadPages() {}

    static PathGraphAccess.Asset.Available<RoadIndex.Page> acquire(PathGraphAccess assets, RoadAssetKey key)
            throws IOException {
        return switch (assets.page(key)) {
            case PathGraphAccess.Asset.Available<RoadIndex.Page> lease -> lease;
            case PathGraphAccess.Asset.Missing ignored -> null;
            case PathGraphAccess.Asset.Failed(var failure) -> throw new IOException("Road page failed: " + key, failure);
        };
    }
}
