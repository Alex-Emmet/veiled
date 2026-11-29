package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalRoutingHierarchy;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

final class ClientNavigationPages implements NavigationGraphAccess.Sharded, AutoCloseable {
    private static final int MAX_OUTSTANDING = 8;
    private final NavigationArtifactIdentity identity;
    private final byte[] header;
    private final PhysicalRoutingHierarchy hierarchy;
    private final NavigationAccounting accounting;
    private final ClientPagedPreload preload;
    private final ClientPathAssets paths;
    private final ClientNavigationDownloads<List<ShardedNavigationPage.Key>, Map<ShardedNavigationPage.Key, NavigationPageLookup>> downloads;
    private final NavigationPageCache cache = new NavigationPageCache();
    private final Map<ShardedNavigationPage.Key, Integer> retryAt = new LinkedHashMap<>();
    private final boolean sharded;
    private Set<ShardedNavigationPage.Key> landingPages = Set.of();
    private NavigationPageId prefetchedOrigin;
    private int tick;
    private boolean closed;

    ClientNavigationPages(NavigationManifestPayload manifest, NavigationAccounting accounting, WorldIoExecutor worker,
            ClientNavigationCache artifacts) throws IOException {
        this.accounting = accounting;
        header = HexFormat.of().parseHex(manifest.pageHeader());
        if (PagedNavigationFile.revision(header) != manifest.revision()) throw new InvalidNavigationArtifactException("Navigation root revision mismatch");
        identity = new NavigationArtifactIdentity(NavigationBytes.contentHash(header, () -> {}),
            PagedNavigationFile.version(header), NavigationGraph.STANDARD_PLAYER);
        hierarchy = PagedNavigationFile.routingHierarchy(header);
        preload = new ClientPagedPreload(manifest, artifacts, accounting, worker, header);
        paths = new ClientPathAssets(manifest, header, accounting, worker, preload, this::decoded);
        sharded = PagedNavigationFile.shardedPaths(identity.formatVersion());
        downloads = new ClientNavigationDownloads<>(manifest, accounting, worker,
            paths.hasCatalogue() ? MAX_OUTSTANDING / 2 : MAX_OUTSTANDING,
            PerformanceStage.NAVIGATION_PHYSICAL_PAGE, PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS,
            keys -> !sharded ? new NavigationTransferAddress(keys.getFirst().coordinate().value())
                : keys.size() == 1 ? new NavigationTransferAddress(keys.getFirst()) : new NavigationTransferAddress(keys),
            (keys, bytes, checkpoint) -> {
                var key = keys.getFirst();
                if (sharded) {
                    var decoded = keys.size() == 1 ? PagedNavigationFile.receiveBatch(header, key, bytes, checkpoint)
                        : PagedNavigationFile.receiveBatch(header, keys, bytes, checkpoint);
                    var lookups = new LinkedHashMap<ShardedNavigationPage.Key, NavigationPageLookup>();
                    for (var page : decoded.reversed()) {
                        lookups.put(page.page() == null ? key : page.page().key(), page.lookup(accounting));
                    }
                    return lookups;
                }
                var decoded = PagedNavigationFile.receive(header, key.coordinate(), bytes, checkpoint);
                var lookup = decoded.page() == null ? new NavigationPageLookup.Absent(decoded.successor())
                    : new NavigationPageLookup.Available(new NavigationPageLease(decoded.page(), accounting));
                return Map.of(key, lookup);
            }, lookups -> lookups.values().forEach(NavigationPageCache::close), this::decoded);
    }

    @Override public NavigationArtifactIdentity identity() { return identity; }
    @Override public ToDoubleFunction<Vec3> remainingCost(PositionTarget target) {
        return hierarchy.to(target);
    }
    boolean preloaded() { return preload.file() != null; }

    @Override public synchronized NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
        if (closed) return new NavigationPageLookup.Failed(key.coordinate(), new java.util.concurrent.CancellationException("Navigation pages retired"));
        var transfer = transferKey(key);
        var cached = cache.acquire(transfer);
        if (cached instanceof NavigationPageLookup.Available || cached instanceof NavigationPageLookup.Absent) return cached;
        var local = preload.file();
        if (local == null) return cached;

        try {
            Runnable checkpoint = new net.methanium.veiled.infrastructure.world.storage.IoCancellation()::check;
            NavigationPageLookup lookup;
            if (sharded) {
                lookup = local.sharded().lookup(transfer, checkpoint).lookup(accounting);
            } else {
                var page = transfer.coordinate();
                var decoded = PagedNavigationFile.receive(header, page, local.transfer(page, checkpoint), checkpoint);
                lookup = decoded.page() == null ? new NavigationPageLookup.Absent(decoded.successor())
                    : new NavigationPageLookup.Available(new NavigationPageLease(decoded.page(), accounting));
            }
            cache.put(transfer, lookup);
            return cache.acquire(transfer);
        } catch (IOException failure) {
            return new NavigationPageLookup.Failed(key.coordinate(), failure);
        }
    }

    synchronized void request(Set<ShardedNavigationPage.Key> pages, int tick) {
        if (pages.isEmpty() || preloaded()) return;
        var keys = new LinkedHashSet<ShardedNavigationPage.Key>();
        for (var page : pages) keys.add(transferKey(page));
        keys.removeIf(key -> cache.contains(key) || retryAt.containsKey(key) || downloads.pending(batch -> batch.contains(key)));
        var batches = new LinkedHashSet<List<ShardedNavigationPage.Key>>();
        var batch = new ArrayList<ShardedNavigationPage.Key>();
        int limit = sharded ? NavigationTransferAddress.MAX_PHYSICAL_PAGES : 1;
        for (var key : keys) {
            batch.add(key);
            if (batch.size() == limit) {
                batches.add(List.copyOf(batch));
                batch.clear();
            }
        }
        if (!batch.isEmpty()) batches.add(List.copyOf(batch));
        downloads.request(batches, tick, ignored -> false, this::failBatch);
    }

    synchronized boolean ready(Set<ShardedNavigationPage.Key> pages) {
        if (preloaded()) return true;
        for (var page : pages) if (cache.contains(transferKey(page))) return true;
        return pages.isEmpty();
    }

    synchronized void prefetchLanding(Vec3 position, Vec3 landing) {
        var keys = new LinkedHashSet<ShardedNavigationPage.Key>();
        for (var point : List.of(landing, position)) {
            for (var page : NavigationSeedValidator.candidatePages(point)) keys.add(ShardedNavigationPage.Key.nodes(page, 0));
        }
        landingPages = keys;
    }

    synchronized void prefetchOrigin(Vec3 position) {
        if (preloaded()) return;
        var page = NavigationPageId.containing(position);
        if (page.equals(prefetchedOrigin)) return;
        prefetchedOrigin = page;
        request(Set.of(ShardedNavigationPage.Key.nodes(page, 0)), tick);
        if (paths.pagedRoads()) requestPaths(Set.of(new RoadAssetKey.Spatial(page, 0)));
    }

    synchronized void prefetchJourney(DestinationKey destination, Vec3 position) {
        if (!paths.pagedRoads() || preloaded()) return;
        requestPaths(Set.of(new RoadAssetKey.Destination(destination)));
        prefetchOrigin(position);
    }

    synchronized void clearLandingPrefetch() { landingPages = Set.of(); }

    private ShardedNavigationPage.Key transferKey(ShardedNavigationPage.Key key) {
        return sharded ? key : ShardedNavigationPage.Key.nodes(key.coordinate(), 0);
    }

    PathGraphAccess pathAccess() { return paths; }
    void requestPaths(Set<PathAssetKey> keys) { paths.request(keys, tick); }
    boolean pathsReady(Set<PathAssetKey> keys) { return paths.ready(keys); }

    int currentTick() { return tick; }

    synchronized void tick(int tick) {
        this.tick = tick;
        retryAt.values().removeIf(deadline -> tick - deadline >= 0);
        paths.tick(tick);
        downloads.tick(tick, this::install, this::failBatch);
        if (preload.tick(tick)) cancelRequests();
        if (!landingPages.isEmpty()) {
            landingPages.removeIf(key -> cache.contains(transferKey(key)));
            request(landingPages, tick);
        }
    }

    private void decoded() {
        var client = Minecraft.getInstance();
        client.execute(() -> {
            synchronized (this) {
                if (closed) return;
                paths.installDecoded();
                downloads.installDecoded(tick, this::install, this::failBatch);
            }
            ClientNavigationService.assetsReady(client, this);
        });
    }

    private void install(List<ShardedNavigationPage.Key> keys, Map<ShardedNavigationPage.Key, NavigationPageLookup> lookups) {
        for (var key : keys.reversed()) {
            var lookup = lookups.get(key);
            if (lookup != null) cache.put(key, lookup);
        }

        for (var entry : lookups.entrySet()) {
            if (!keys.contains(entry.getKey())) cache.putPrefetched(entry.getKey(), entry.getValue());
        }
    }

    synchronized void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (payload.page() == -1) {
            preload.fragment(payload, tick);
        } else if (payload.page() < -1) paths.fragment(payload, tick);
        else {
            var key = payload.address().physical();
            if (sharded != (key != null)) return;
            PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS, 1);
            var keys = sharded ? payload.address().physicalPages() : List.of(transferKey(
                ShardedNavigationPage.Key.nodes(new NavigationPageId(payload.page()), 0)));
            if (keys.isEmpty()) keys = List.of(key);
            downloads.fragment(keys, payload, tick, this::failBatch);
        }
    }

    private void failBatch(List<ShardedNavigationPage.Key> keys, Throwable failure) {
        for (var key : keys) fail(key, failure);
    }

    private void fail(ShardedNavigationPage.Key page, Throwable failure) {
        if (NavigationAssetException.retryable(failure)) {
            retryAt.put(page, tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS);
            return;
        }
        if (!cache.contains(page)) cache.put(page, new NavigationPageLookup.Failed(page.coordinate(), failure));
        ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
    }

    synchronized void cancelRequests() {
        clearLandingPrefetch();
        paths.cancelRequests();
        downloads.cancelRequests();
    }

    @Override public synchronized void close() {
        closed = true;
        paths.close();
        downloads.close();
        preload.close();
        retryAt.clear();
        cache.close();
    }
}
