package net.methanium.veiled.infrastructure.navigation.path;

import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

final class PagedRoadTestAssets implements PathGraphAccess {
    private final Map<RoadAssetKey, RoadIndex.Page> pages;
    private final AtomicInteger leases = new AtomicInteger();
    private final List<RoadAssetKey> requests = new ArrayList<>();
    private int reads;

    PagedRoadTestAssets(Map<RoadAssetKey, RoadIndex.Page> pages) {
        this.pages = pages;
    }

    int activeLeases() { return leases.get(); }
    int reads() { return reads; }
    List<RoadAssetKey> requests() { return requests; }

    @Override public boolean hasCatalogue() { return true; }
    @Override public boolean pagedRoads() { return true; }
    @Override public Asset<PathCatalogue> catalogue() { throw new UnsupportedOperationException(); }
    @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) { throw new UnsupportedOperationException(); }

    @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) {
        reads++;
        requests.add(key);
        var page = pages.get(key);
        if (page == null) return new Asset.Missing<>();
        leases.incrementAndGet();
        return new Asset.Available<>(page, leases::decrementAndGet);
    }
}
