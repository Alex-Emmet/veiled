package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Set;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientNavigationPages implements NavigationGraphAccess, AutoCloseable {
    private static final int MAX_OUTSTANDING = 8;
    private static final int MAX_RESIDENT = 64;
    private static final long MAX_RESIDENT_UNITS = 2_000_000;
    private final NavigationArtifactIdentity identity;
    private final ClientPathAssets paths;
    private final ClientNavigationDownloads<NavigationPageId, NavigationPageLookup> downloads;
    private final LinkedHashMap<NavigationPageId, NavigationPageLookup> cache = new LinkedHashMap<>(64, .75f, true);
    private int tick;
    private long retainedUnits;
    private boolean closed;

    ClientNavigationPages(NavigationManifestPayload manifest, NavigationAccounting accounting, WorldIoExecutor worker) throws IOException {
        byte[] header = HexFormat.of().parseHex(manifest.pageHeader());
        if (PagedNavigationFile.revision(header) != manifest.revision()) throw new InvalidNavigationArtifactException("Navigation root revision mismatch");
        identity = new NavigationArtifactIdentity(NavigationBytes.contentHash(header, () -> {}),
            PagedNavigationFile.version(header), NavigationGraph.STANDARD_PLAYER);
        paths = new ClientPathAssets(manifest, header, accounting, worker);
        downloads = new ClientNavigationDownloads<>(manifest, accounting, worker,
            paths.hasCatalogue() ? MAX_OUTSTANDING / 2 : MAX_OUTSTANDING, NavigationPageId::value, (page, bytes, checkpoint) -> {
                var decoded = PagedNavigationFile.receive(header, page, bytes, checkpoint);
                return decoded.page() == null ? new NavigationPageLookup.Absent(decoded.successor())
                    : new NavigationPageLookup.Available(new NavigationPageLease(decoded.page(), accounting));
            }, ClientNavigationPages::release);
    }

    @Override public NavigationArtifactIdentity identity() { return identity; }

    @Override public synchronized NavigationPageLookup acquire(NavigationPageId page) {
        if (closed) return new NavigationPageLookup.Failed(page, new java.util.concurrent.CancellationException("Navigation pages retired"));
        var result = cache.get(page);
        if (result instanceof NavigationPageLookup.Available available)
            return new NavigationPageLookup.Available(available.lease().retain());
        return result == null ? new NavigationPageLookup.Missing(page) : result;
    }

    synchronized void request(Set<NavigationPageId> pages, int tick) {
        downloads.request(pages, tick, cache::containsKey, this::fail);
    }

    synchronized boolean ready(Set<NavigationPageId> pages) {
        for (var page : pages) if (cache.containsKey(page)) return true;
        return pages.isEmpty();
    }

    PathGraphAccess pathAccess() { return paths; }
    void requestPaths(Set<PathAssetKey> keys) { paths.request(keys, tick); }
    boolean pathsReady(Set<PathAssetKey> keys) { return paths.ready(keys); }

    int currentTick() { return tick; }

    synchronized void tick(int tick) {
        this.tick = tick;
        paths.tick(tick);
        downloads.tick(tick, this::finish, this::fail);
    }

    synchronized void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (payload.page() < -1) paths.fragment(payload, tick);
        else downloads.fragment(new NavigationPageId(payload.page()), payload, tick, this::fail);
    }

    private void fail(NavigationPageId page, Throwable failure) {
        finish(page, new NavigationPageLookup.Failed(page, failure));
        ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
    }

    private void finish(NavigationPageId page, NavigationPageLookup result) {
        var previous = cache.put(page, result);
        retainedUnits += units(result) - units(previous);
        release(previous);
        while (cache.size() > MAX_RESIDENT || cache.size() > 1 && retainedUnits > MAX_RESIDENT_UNITS) {
            var evicted = cache.pollFirstEntry().getValue();
            retainedUnits -= units(evicted);
            release(evicted);
        }
    }

    private static long units(NavigationPageLookup result) {
        return result instanceof NavigationPageLookup.Available available ? available.lease().units() : 0;
    }

    private static void release(NavigationPageLookup result) {
        if (result instanceof NavigationPageLookup.Available available) available.lease().close();
    }

    synchronized void cancelRequests() {
        paths.cancelRequests();
        downloads.cancelRequests();
    }

    @Override public synchronized void close() {
        closed = true;
        paths.close();
        downloads.close();
        cache.values().forEach(ClientNavigationPages::release);
        cache.clear();
        retainedUnits = 0;
    }
}
