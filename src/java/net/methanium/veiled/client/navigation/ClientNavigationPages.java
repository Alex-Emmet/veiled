package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalRoutingHierarchy;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationReadFailurePayload;
import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

final class ClientNavigationPages implements NavigationGraphAccess.Sharded {
    sealed interface Dependencies permits Ready, PhysicalPages, PathPages {}
    enum Ready implements Dependencies { INSTANCE }
    record PhysicalPages(Set<ShardedNavigationPage.Key> keys) implements Dependencies {}
    record PathPages(Set<PathAssetKey> keys) implements Dependencies {}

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
    private final Set<ShardedNavigationPage.Key> individualReads = new LinkedHashSet<>();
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
        int format = PagedNavigationFile.version(header);
        identity = new NavigationArtifactIdentity(NavigationBytes.contentHash(header, () -> {}), format,
            PagedNavigationFile.movement(format).id());
        hierarchy = PagedNavigationFile.routingHierarchy(header);
        preload = new ClientPagedPreload(manifest, artifacts, accounting, worker, header);
        var budget = new ClientNavigationTransferBudget();
        paths = new ClientPathAssets(manifest, header, accounting, worker, preload, budget, this::decoded);
        sharded = PagedNavigationFile.shardedPaths(identity.formatVersion());
        downloads = new ClientNavigationDownloads<>(manifest, accounting, worker, budget, ClientPlayNetworking::send,
            PerformanceStage.NAVIGATION_PHYSICAL_PAGE, PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_REQUESTS,
            keys -> !sharded ? new NavigationTransferAddress(keys.getFirst().coordinate().value())
                : keys.size() == 1 && !individualReads.contains(keys.getFirst())
                    ? new NavigationTransferAddress(keys.getFirst()) : new NavigationTransferAddress(keys),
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
    boolean preloaded() { return preload.preloaded(); }

    @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
        return acquire(key, () -> {});
    }

    @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key, Runnable checkpoint) {
        checkpoint.run();
        var transfer = transferKey(key);
        ClientNavigationReader.Read read;
        synchronized (this) {
            if (closed) return retiredLookup(key);
            var cached = cache.acquire(transfer);
            if (cached instanceof NavigationPageLookup.Available || cached instanceof NavigationPageLookup.Absent) return cached;
            read = preload.retainReader();
            if (read == null) return cached;
        }

        NavigationPageLookup decoded = null;
        try (read; var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_LOCAL_PHYSICAL_READ)) {
            var local = read.file();
            if (sharded) {
                decoded = local.sharded().lookup(transfer, checkpoint).lookup(accounting);
            } else {
                var page = transfer.coordinate();
                var data = PagedNavigationFile.receive(header, page, local.transfer(page, checkpoint), checkpoint);
                decoded = data.page() == null ? new NavigationPageLookup.Absent(data.successor())
                    : new NavigationPageLookup.Available(new NavigationPageLease(data.page(), accounting));
            }
            checkpoint.run();

            synchronized (this) {
                if (closed || !preload.owns(read)) return retiredLookup(key);
                var winner = cache.acquire(transfer);
                if (winner instanceof NavigationPageLookup.Available || winner instanceof NavigationPageLookup.Absent) return winner;
                cache.put(transfer, decoded);
                decoded = null;
                return cache.acquire(transfer);
            }
        } catch (IOException failure) {
            synchronized (this) {
                if (closed || !preload.owns(read)) return retiredLookup(key);
                if (failure instanceof ClosedChannelException) failure = preload.readerFailed(read, failure);
            }
            return new NavigationPageLookup.Failed(key.coordinate(), failure);
        } finally {
            NavigationPageCache.close(decoded);
        }
    }

    private static NavigationPageLookup retiredLookup(ShardedNavigationPage.Key key) {
        return new NavigationPageLookup.Failed(key.coordinate(), new CancellationException("Navigation pages retired"));
    }

    synchronized void request(Set<ShardedNavigationPage.Key> pages, int tick) { request(pages, tick, false); }

    private synchronized void request(Set<ShardedNavigationPage.Key> pages, int tick, boolean blocking) {
        if (pages.isEmpty() || preloaded()) return;
        var keys = new LinkedHashSet<ShardedNavigationPage.Key>();
        for (var page : pages) keys.add(transferKey(page));
        var required = blocking ? keys.getFirst() : null;
        if (required != null && downloads.promote(batch -> batch.contains(required))) blocking = false;
        keys.removeIf(key -> cache.contains(key) || retryAt.containsKey(key) || downloads.pending(batch -> batch.contains(key)));
        blocking &= keys.contains(required);
        var batches = new LinkedHashSet<List<ShardedNavigationPage.Key>>();
        var batch = new ArrayList<ShardedNavigationPage.Key>();
        int limit = sharded ? NavigationTransferAddress.MAX_PHYSICAL_PAGES : 1;
        for (var key : keys) {
            if (individualReads.contains(key)) {
                if (!batch.isEmpty()) {
                    batches.add(List.copyOf(batch));
                    batch.clear();
                }
                batches.add(List.of(key));
                continue;
            }
            batch.add(key);
            if (batch.size() == limit) {
                batches.add(List.copyOf(batch));
                batch.clear();
            }
        }
        if (!batch.isEmpty()) batches.add(List.copyOf(batch));
        downloads.request(batches, blocking, tick, ignored -> false, this::failBatch);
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
        var keys = new LinkedHashSet<PathAssetKey>();
        keys.add(new RoadAssetKey.Destination(destination));
        if (PagedNavigationFile.indexedDestinationPolicies(identity().formatVersion())) keys.add(new RoadAssetKey.InteriorOrigin(position));
        if (PagedNavigationFile.corridorEnvelopes(identity().formatVersion())) keys.add(new RoadAssetKey.EntryOrigin(position, 0));
        requestPaths(keys);
        prefetchOrigin(position);
    }

    synchronized void clearLandingPrefetch() { landingPages = Set.of(); }

    private ShardedNavigationPage.Key transferKey(ShardedNavigationPage.Key key) {
        return sharded ? key : ShardedNavigationPage.Key.nodes(key.coordinate(), 0);
    }

    boolean ready(Dependencies needed) {
        return switch (needed) {
            case Ready ignored -> true;
            case PhysicalPages(var keys) -> ready(keys);
            case PathPages(var keys) -> pathsReady(keys);
        };
    }

    void request(Dependencies needed) {
        switch (needed) {
            case Ready ignored -> {}
            case PhysicalPages(var keys) -> request(keys, tick, true);
            case PathPages(var keys) -> paths.request(keys, true, tick);
        }
    }

    PathGraphAccess pathAccess() { return paths; }
    void requestPaths(Set<PathAssetKey> keys) { paths.request(keys, false, tick); }
    boolean pathsReady(Set<PathAssetKey> keys) { return paths.ready(keys); }

    int currentTick() { return tick; }

    synchronized boolean tick(int tick) {
        if (closed) return false;
        this.tick = tick;
        retryAt.values().removeIf(deadline -> tick - deadline >= 0);
        paths.tick(tick);
        downloads.tick(tick, this::install, this::failBatch);
        boolean readinessChanged = preload.tick(tick);
        if (readinessChanged && preloaded()) cancelRequests();
        if (!individualReads.isEmpty()) request(individualReads, tick);
        if (!landingPages.isEmpty()) {
            landingPages.removeIf(key -> cache.contains(transferKey(key)));
            request(landingPages, tick);
        }
        return readinessChanged;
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
        individualReads.removeAll(lookups.keySet());
    }

    synchronized void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (payload.page() == -1) {
            preload.fragment(payload, tick);
        } else if (payload.page() < -1) paths.fragment(payload, tick);
        else {
            var keys = addressedPages(payload.address());
            if (keys.isEmpty()) return;
            PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_PHYSICAL_PAGE_FRAGMENTS, 1);
            downloads.fragment(keys, payload, tick, this::failBatch);
        }
    }

    synchronized void readFailed(NavigationReadFailurePayload payload, int tick) {
        var address = payload.address();
        boolean refused = payload.kind() == NavigationReadFailureKind.BUSY;
        if (address.preloadPage() >= 0) {
            if (refused) preload.refused(address, tick);
            else preload.readFailed(address, payload.kind().retryable(), tick);
            return;
        }
        if (refused) {
            if (address.value() < -1) paths.refused(address, tick);
            else {
                var keys = addressedPages(address);
                if (!keys.isEmpty()) downloads.refused(keys, address.attempt(), tick);
            }
            return;
        }
        var storageKind = switch (payload.kind()) {
            case TRANSIENT_TRANSFER, BUSY -> NavigationAssetException.Kind.TRANSIENT_TRANSFER;
            case INCOMPATIBLE_ARTIFACT -> NavigationAssetException.Kind.INCOMPATIBLE_ARTIFACT;
            case INVALID_ARTIFACT -> NavigationAssetException.Kind.INVALID_ARTIFACT;
            case READ_UNAVAILABLE -> NavigationAssetException.Kind.READ_UNAVAILABLE;
        };
        var failure = new NavigationAssetException(storageKind, "Server could not read the requested navigation asset", null);
        if (address.value() < -1) {
            paths.readFailed(address, failure, tick);
        } else {
            var keys = addressedPages(address);
            if (!keys.isEmpty()) downloads.readFailed(keys, address.attempt(), failure, tick, this::failBatch);
        }
    }

    private List<ShardedNavigationPage.Key> addressedPages(NavigationTransferAddress address) {
        var key = address.physical();
        if (sharded != (key != null)) return List.of();
        if (!sharded) return List.of(transferKey(ShardedNavigationPage.Key.nodes(new NavigationPageId(address.value()), 0)));
        return address.physicalPages().isEmpty() ? List.of(key) : address.physicalPages();
    }

    private void failBatch(List<ShardedNavigationPage.Key> keys, Throwable failure) {
        if (sharded && !NavigationAssetException.retryable(failure)
                && (keys.size() > 1 || !individualReads.contains(keys.getFirst()))) {
            for (var key : keys) {
                if (cache.contains(key) || individualReads.contains(key)) continue;
                if (individualReads.size() == MAX_OUTSTANDING * NavigationTransferAddress.MAX_PHYSICAL_PAGES)
                    individualReads.remove(individualReads.iterator().next());
                individualReads.add(key);
            }
            return;
        }
        for (var key : keys) fail(key, failure);
    }

    private void fail(ShardedNavigationPage.Key page, Throwable failure) {
        if (NavigationAssetException.retryable(failure)) {
            retryAt.put(page, tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS);
            return;
        }
        individualReads.remove(page);
        if (!cache.contains(page)) cache.put(page, new NavigationPageLookup.Failed(page.coordinate(), failure));
        ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
    }

    synchronized void cancelRequests() {
        clearLandingPrefetch();
        individualReads.clear();
        paths.cancelRequests();
        downloads.cancelRequests();
    }

    synchronized CompletableFuture<Void> retire() {
        if (!closed) {
            closed = true;
            paths.close();
            downloads.close();
            retryAt.clear();
            individualReads.clear();
            cache.close();
        }
        return preload.retire();
    }

}
