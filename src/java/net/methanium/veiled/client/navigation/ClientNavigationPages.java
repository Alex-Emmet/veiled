package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientNavigationPages implements NavigationGraphAccess.Sharded, AutoCloseable {
    private static final int MAX_OUTSTANDING = 8;
    private final NavigationArtifactIdentity identity;
    private final ClientPathAssets paths;
    private final ClientNavigationDownloads<ShardedNavigationPage.Key, Map<ShardedNavigationPage.Key, NavigationPageLookup>> downloads;
    private final NavigationPageCache cache = new NavigationPageCache();
    private final Map<ShardedNavigationPage.Key, Integer> retryAt = new LinkedHashMap<>();
    private final boolean sharded;
    private int tick;
    private boolean closed;

    ClientNavigationPages(NavigationManifestPayload manifest, NavigationAccounting accounting, WorldIoExecutor worker) throws IOException {
        byte[] header = HexFormat.of().parseHex(manifest.pageHeader());
        if (PagedNavigationFile.revision(header) != manifest.revision()) throw new InvalidNavigationArtifactException("Navigation root revision mismatch");
        identity = new NavigationArtifactIdentity(NavigationBytes.contentHash(header, () -> {}),
            PagedNavigationFile.version(header), NavigationGraph.STANDARD_PLAYER);
        paths = new ClientPathAssets(manifest, header, accounting, worker);
        sharded = PagedNavigationFile.shardedPaths(identity.formatVersion());
        downloads = new ClientNavigationDownloads<>(manifest, accounting, worker,
            paths.hasCatalogue() ? MAX_OUTSTANDING / 2 : MAX_OUTSTANDING,
            key -> sharded ? new NavigationTransferAddress(key) : new NavigationTransferAddress(key.coordinate().value()),
            (key, bytes, checkpoint) -> {
                if (sharded) {
                    var decoded = PagedNavigationFile.receiveBatch(header, key, bytes, checkpoint);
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
            }, lookups -> lookups.values().forEach(NavigationPageCache::close));
    }

    @Override public NavigationArtifactIdentity identity() { return identity; }

    @Override public synchronized NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
        if (closed) return new NavigationPageLookup.Failed(key.coordinate(), new java.util.concurrent.CancellationException("Navigation pages retired"));
        return cache.acquire(transferKey(key));
    }

    synchronized void request(Set<ShardedNavigationPage.Key> pages, int tick) {
        var keys = new java.util.LinkedHashSet<ShardedNavigationPage.Key>();
        for (var page : pages) keys.add(transferKey(page));
        downloads.request(keys, tick, key -> cache.contains(key) || retryAt.containsKey(key), this::fail);
    }

    synchronized boolean ready(Set<ShardedNavigationPage.Key> pages) {
        for (var page : pages) if (cache.contains(transferKey(page))) return true;
        return pages.isEmpty();
    }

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
        downloads.tick(tick, (key, lookups) -> lookups.forEach(cache::put), this::fail);
    }

    synchronized void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (payload.page() < -1) paths.fragment(payload, tick);
        else {
            var key = payload.address().physical();
            if (sharded == (key != null))
                downloads.fragment(sharded ? key : ShardedNavigationPage.Key.nodes(new NavigationPageId(payload.page()), 0),
                    payload, tick, this::fail);
        }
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
        paths.cancelRequests();
        downloads.cancelRequests();
    }

    @Override public synchronized void close() {
        closed = true;
        paths.close();
        downloads.close();
        retryAt.clear();
        cache.close();
    }
}
