package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalRoutingHierarchy;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationBatchHistory;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.minecraft.world.phys.Vec3;

final class NavigationComparisonCache extends PagedRoadTestAssets implements NavigationGraphAccess.Sharded, AutoCloseable {
    private static final Runnable CHECKPOINT = () -> {};
    final NavigationAccounting accounting = new NavigationAccounting();
    final NavigationPageCache pages = new NavigationPageCache();
    final boolean batched;
    final NavigationBatchHistory delivery;
    final boolean grouped;
    final LinkedHashMap<RoadAssetKey, CachedRoad> roads = new LinkedHashMap<>(64, .75f, true);
    final LinkedHashMap<RoadAssetKey, CachedRoad> bundledRoads = new LinkedHashMap<>();
    final PagedNavigationFile file;
    final byte[] header;
    final PhysicalRoutingHierarchy hierarchy;
    final boolean present;
    long pageRequests, pageLookups, catalogueRequests, chunkRequests, transferBytes, transferFragments, largestTransfer;
    long serveNanos, decodeNanos;

    NavigationComparisonCache(PagedNavigationFile file, boolean batched) throws IOException {
        this(file, batched, null, false);
    }

    NavigationComparisonCache(PagedNavigationFile file, boolean batched, NavigationBatchHistory delivery, boolean grouped) throws IOException {
        this.file = file;
        this.batched = batched;
        this.delivery = delivery;
        this.grouped = grouped;
        header = file.header();
        hierarchy = PagedNavigationFile.routingHierarchy(header);
        present = PagedNavigationFile.hasPaths(header);
    }

    @Override public NavigationArtifactIdentity identity() { return file.identity(); }
    @Override public ToDoubleFunction<Vec3> remainingCost(PositionTarget target) { return hierarchy.to(target); }
    @Override public boolean hasCatalogue() { return present; }
    @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) {
        var road = roads.get(key);
        if (road == null) {
            road = bundledRoads.remove(key);
            if (road != null) installRoad(key, road);
        }
        return asset(road == null ? null : road.page());
    }

    @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
        pageLookups++;
        return pages.acquire(key);
    }

    void requestPages(Set<ShardedNavigationPage.Key> ids) throws IOException {
        int budget = NavigationTransferData.FRAGMENT_BYTES * AssetSendScheduler.MAX_PEER_PER_TICK;
        if (grouped) {
            var missing = ids.stream().filter(key -> !pages.contains(key))
                .limit(NavigationTransferAddress.MAX_PHYSICAL_PAGES).toList();
            if (missing.size() > 1) {
                pageRequests++;
                long serving = System.nanoTime();
                var batch = file.sharded().transferRequested(missing, budget,
                    delivery.snapshot(net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile.localityAnchor(missing)),
                    CHECKPOINT);
                delivery.sent(batch.included());
                long decoding = System.nanoTime();
                serveNanos += decoding - serving;
                var decoded = PagedNavigationFile.receiveBatch(header, missing, transfer(batch.bytes()), CHECKPOINT);
                installPhysical(missing, decoded);
                decodeNanos += System.nanoTime() - decoding;
                return;
            }
        }
        for (var id : ids.stream().sorted().toList()) {
            if (pages.contains(id)) continue;
            pageRequests++;
            long serving = System.nanoTime();
            byte[] bytes = physicalTransfer(id, budget);
            long decoding = System.nanoTime();
            serveNanos += decoding - serving;
            var received = PagedNavigationFile.receiveBatch(header, id, transfer(bytes), CHECKPOINT);
            installPhysical(List.of(id), received);
            decodeNanos += System.nanoTime() - decoding;
        }
    }

    private void installPhysical(List<ShardedNavigationPage.Key> requested, List<ShardedNavigationFile.ReceivedPage> decoded) {
        var extras = new LinkedHashMap<ShardedNavigationPage.Key, NavigationPageLookup>();
        for (var page : decoded.reversed()) {
            var key = page.page() == null ? requested.getFirst() : page.page().key();
            var lookup = page.lookup(accounting);
            if (requested.contains(key)) pages.put(key, lookup);
            else extras.put(key, lookup);
        }
        extras.forEach(pages::putPrefetched);
    }

    private byte[] physicalTransfer(ShardedNavigationPage.Key key, int budget) throws IOException {
        if (!batched) return file.transfer(key, CHECKPOINT);
        if (delivery == null) return file.transferBatch(key, budget, CHECKPOINT);
        var batch = file.sharded().transferBatch(key, budget, delivery.snapshot(key), CHECKPOINT);
        delivery.sent(batch.included());
        return batch.bytes();
    }

    void requestPaths(Set<PathAssetKey> keys) throws IOException {
        for (var key : keys) {
            var road = (RoadAssetKey) key;
            if (roads.get(road) != null || bundledRoads.containsKey(road)) continue;
            long serving = System.nanoTime();
            byte[] bytes = file.transferPath(key, CHECKPOINT);
            long decoding = System.nanoTime();
            serveNanos += decoding - serving;
            var response = PagedNavigationFile.receiveRoadTransfer(header, road, transfer(bytes), CHECKPOINT);
            for (var entry : response.bundled().entrySet()) {
                var child = entry.getKey();
                if (roads.get(child) != null || bundledRoads.containsKey(child)) continue;
                bundledRoads.put(child, retainRoad(entry.getValue()));
                if (bundledRoads.size() > 64) bundledRoads.pollFirstEntry().getValue().charge().close();
            }
            installRoad(road, retainRoad(response.page()));
            if (response.page() instanceof RoadIndex.Geometry) chunkRequests++;
            else catalogueRequests++;
            decodeNanos += System.nanoTime() - decoding;
        }
    }

    private CachedRoad retainRoad(RoadIndex.Page page) {
        long units = page instanceof RoadIndex.Geometry geometry
            ? geometry.pieces().stream().mapToLong(piece -> 1L + piece.passage().size() + piece.portals().size()).sum() : 1;
        return new CachedRoad(page, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, units));
    }

    private void installRoad(RoadAssetKey key, CachedRoad page) {
        var previous = roads.put(key, page);
        if (previous != null) previous.charge().close();
        if (roads.size() > 64) roads.pollFirstEntry().getValue().charge().close();
    }

    void resetCounters() {
        pageRequests = pageLookups = catalogueRequests = chunkRequests = transferBytes = transferFragments = largestTransfer = 0;
        serveNanos = decodeNanos = 0;
    }

    private byte[] transfer(byte[] bytes) {
        transferBytes += bytes.length;
        transferFragments += Math.ceilDiv(bytes.length, NavigationTransferData.FRAGMENT_BYTES);
        largestTransfer = Math.max(largestTransfer, bytes.length);
        return bytes;
    }

    private record CachedRoad(RoadIndex.Page page, NavigationAccounting.Charge charge) {}

    private static <T> Asset<T> asset(T value) {
        return value == null ? new Asset.Missing<>() : new Asset.Available<>(value);
    }

    @Override public void close() {
        pages.close();
        roads.values().forEach(road -> road.charge().close());
        bundledRoads.values().forEach(road -> road.charge().close());
    }
}
