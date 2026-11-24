package net.methanium.veiled.infrastructure.navigation.path;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

final class PagedRoadTestAssets implements PathGraphAccess {
    private final Map<RoadAssetKey, RoadIndex.Page> pages;
    private final AtomicInteger leases = new AtomicInteger();

    PagedRoadTestAssets(Map<RoadAssetKey, RoadIndex.Page> pages) {
        this.pages = pages;
    }

    int activeLeases() { return leases.get(); }

    @Override public boolean hasCatalogue() { return true; }
    @Override public boolean pagedRoads() { return true; }
    @Override public Asset<PathCatalogue> catalogue() { throw new UnsupportedOperationException(); }
    @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) { throw new UnsupportedOperationException(); }

    @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) {
        var page = pages.get(key);
        if (page == null) return new Asset.Missing<>();
        leases.incrementAndGet();
        return new Asset.Available<>(page, leases::decrementAndGet);
    }
}
