package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientPathAssets implements PathGraphAccess, AutoCloseable {
    private static final PathAssetKey CATALOGUE = new PathAssetKey.Catalogue();
    private static final int MAX_OUTSTANDING = 4;
    private static final int MAX_CHUNKS = 64;
    private static final class Decoded implements AutoCloseable {
        private final PathCatalogue catalogue;
        private final List<CompiledPathPiece> pieces;
        private final RoadIndex.Page road;
        private final NavigationAccounting.Charge charge;
        private int owners = 1;

        private Decoded(PathCatalogue catalogue, List<CompiledPathPiece> pieces, RoadIndex.Page road,
                NavigationAccounting.Charge charge) {
            this.catalogue = catalogue;
            this.pieces = pieces;
            this.road = road;
            this.charge = charge;
        }

        synchronized <T> Asset.Available<T> acquire(T value) {
            owners++;
            return new Asset.Available<>(value, this::close);
        }

        @Override public synchronized void close() {
            if (--owners == 0) charge.close();
        }
    }

    private record Cached(Decoded decoded, Throwable failure, int retryAt) {
        boolean expired(int tick) { return NavigationAssetException.retryable(failure) && tick - retryAt >= 0; }
        void close() { if (decoded != null) decoded.close(); }
    }

    private final byte[] header;
    private final boolean present;
    private final boolean pagedRoads;
    private final NavigationAccounting accounting;
    private final ClientNavigationDownloads<PathAssetKey, Decoded> downloads;
    private final LinkedHashMap<PathAssetKey, Cached> chunks = new LinkedHashMap<>(64, .75f, true);
    private Cached catalogue;
    private int tick;

    ClientPathAssets(NavigationManifestPayload manifest, byte[] header, NavigationAccounting accounting,
            WorldIoExecutor worker) throws IOException {
        this.header = header;
        this.accounting = accounting;
        present = PagedNavigationFile.hasPaths(header);
        pagedRoads = PagedNavigationFile.shardedPaths(PagedNavigationFile.version(header));
        downloads = new ClientNavigationDownloads<>(manifest, accounting, worker, MAX_OUTSTANDING,
            NavigationTransferAddress::authored, this::decode, Decoded::close);
    }

    @Override public boolean hasCatalogue() { return present; }
    @Override public boolean pagedRoads() { return pagedRoads; }

    @Override public synchronized Asset<PathCatalogue> catalogue() {
        return asset(CATALOGUE, decoded -> decoded.catalogue);
    }

    @Override public synchronized Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) {
        return asset(key, decoded -> decoded.pieces);
    }

    @Override public synchronized Asset<RoadIndex.Page> page(RoadAssetKey key) {
        return asset(key, decoded -> decoded.road);
    }

    private <T> Asset<T> asset(PathAssetKey key, Function<Decoded, T> value) {
        var entry = cachedEntry(key);
        if (entry == null) return new Asset.Missing<>();
        if (entry.failure() != null) return new Asset.Failed<>(entry.failure());
        return entry.decoded().acquire(value.apply(entry.decoded()));
    }

    synchronized boolean ready(Set<PathAssetKey> keys) {
        return keys.isEmpty() || keys.stream().anyMatch(this::cached);
    }

    private boolean cached(PathAssetKey key) {
        return cachedEntry(key) != null;
    }

    private Cached cachedEntry(PathAssetKey key) {
        boolean isCatalogue = key.equals(CATALOGUE);
        var cached = isCatalogue ? catalogue : chunks.get(key);
        if (cached != null && cached.expired(tick)) {
            if (isCatalogue) catalogue = null;
            else chunks.remove(key);
            return null;
        }
        return cached;
    }

    synchronized void request(Set<PathAssetKey> keys, int tick) {
        if (present) downloads.request(keys, tick, this::cached, this::fail);
    }

    synchronized void tick(int tick) {
        this.tick = tick;
        downloads.tick(tick, (key, value) -> finish(key, new Cached(value, null, 0)), this::fail);
    }

    synchronized void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (pagedRoads == (payload.address().road() != null))
            downloads.fragment(payload.address().authored(), payload, tick, this::fail);
    }

    private void fail(PathAssetKey key, Throwable failure) {
        if (!NavigationAssetException.retryable(failure)) {
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        }
        finish(key, new Cached(null, failure, tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS));
    }

    private Decoded decode(PathAssetKey key, byte[] bytes, Runnable checkpoint) throws IOException {
        if (key instanceof RoadAssetKey road) {
            var data = PagedNavigationFile.receiveRoad(header, road, bytes, checkpoint);
            long units = switch (data) {
                case RoadIndex.Geometry(var pieces) -> geometryUnits(pieces);
                case RoadIndex.Spatial(var points, var more) -> 1L + points.size() * 3;
                case RoadIndex.Interior(var entries, var more) -> 1L + entries.size() * 4;
                case RoadIndex.Outgoing(var routes, var more) -> 1L + routes.size() * 3;
                case RoadIndex.Dependencies(var positions, var more) -> 1L + positions.size();
                case RoadIndex.Approach _, RoadIndex.Point _ -> 3L;
                default -> 1L;
            };
            return new Decoded(null, null, data, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, units));
        }
        if (key.equals(CATALOGUE)) {
            var data = PagedNavigationFile.receiveCatalogue(header, bytes, checkpoint);
            return new Decoded(data, null, null, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, data.retainedUnits()));
        }
        var pieces = PagedNavigationFile.receiveChunk(header, key, bytes, checkpoint);
        return new Decoded(null, pieces, null, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, geometryUnits(pieces)));
    }

    private static long geometryUnits(List<CompiledPathPiece> pieces) {
        return pieces.stream().mapToLong(piece -> 1L + piece.passage().size() + piece.portals().size()).sum();
    }

    private void finish(PathAssetKey key, Cached result) {
        if (key.equals(CATALOGUE)) {
            if (catalogue != null) catalogue.close();
            catalogue = result;
            return;
        }
        var previous = chunks.put(key, result);
        if (previous != null) previous.close();
        if (chunks.size() > MAX_CHUNKS) chunks.pollFirstEntry().getValue().close();
    }

    synchronized void cancelRequests() {
        downloads.cancelRequests();
    }

    @Override public synchronized void close() {
        downloads.close();
        if (catalogue != null) catalogue.close();
        catalogue = null;
        chunks.values().forEach(Cached::close);
        chunks.clear();
    }
}
