package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.util.concurrent.CancellationException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientPathAssets implements PathGraphAccess, AutoCloseable {
    private static final PathAssetKey CATALOGUE = new PathAssetKey.Catalogue();
    private static final int MAX_CHUNKS = 64;
    private static final class Decoded implements AutoCloseable {
        private final PathCatalogue catalogue;
        private final List<CompiledPathPiece> pieces;
        private final RoadIndex.Page road;
        private final NavigationAccounting.Charge charge;
        private Map<RoadAssetKey, Decoded> bundled = Map.of();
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
            if (--owners == 0) {
                charge.close();
                bundled.values().forEach(Decoded::close);
            }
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
    private final ClientPagedPreload preload;
    private final ClientNavigationDownloads<PathAssetKey, Decoded> downloads;
    private final LinkedHashMap<PathAssetKey, Cached> chunks = new LinkedHashMap<>(64, .75f, true);
    private final LinkedHashMap<PathAssetKey, Decoded> prefetched = new LinkedHashMap<>();
    private Cached catalogue;
    private int tick;
    private boolean closed;

    ClientPathAssets(NavigationManifestPayload manifest, byte[] header, NavigationAccounting accounting,
            WorldIoExecutor worker, ClientPagedPreload preload, ClientNavigationTransferBudget budget, Runnable decoded) throws IOException {
        this.header = header;
        this.accounting = accounting;
        this.preload = preload;
        present = PagedNavigationFile.hasPaths(header);
        pagedRoads = PagedNavigationFile.shardedPaths(PagedNavigationFile.version(header));
        downloads = new ClientNavigationDownloads<>(manifest, accounting, worker, budget, ClientPlayNetworking::send,
            PerformanceStage.NAVIGATION_ROAD_PAGE, PerformanceCounter.NAVIGATION_ROAD_PAGE_REQUESTS,
            NavigationTransferAddress::authored, this::decode, Decoded::close, decoded);
    }

    @Override public boolean hasCatalogue() { return present; }
    @Override public boolean pagedRoads() { return pagedRoads; }

    @Override public Asset<PathCatalogue> catalogue() { return catalogue(() -> {}); }
    @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) { return chunk(key, () -> {}); }
    @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) { return page(key, () -> {}); }

    @Override public Asset<PathCatalogue> catalogue(Runnable checkpoint) {
        return asset(CATALOGUE, decoded -> decoded.catalogue, checkpoint);
    }

    @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key, Runnable checkpoint) {
        return asset(key, decoded -> decoded.pieces, checkpoint);
    }

    @Override public Asset<RoadIndex.Page> page(RoadAssetKey key, Runnable checkpoint) {
        return asset(key, decoded -> decoded.road, checkpoint);
    }

    private <T> Asset<T> asset(PathAssetKey key, Function<Decoded, T> value, Runnable checkpoint) {
        checkpoint.run();
        ClientNavigationReader.Read read;
        synchronized (this) {
            if (closed) return retiredAsset();
            var entry = promote(key);
            if (entry != null && entry.decoded() != null) return entry.decoded().acquire(value.apply(entry.decoded()));
            read = preload.retainReader();
            if (read == null) return entry == null ? new Asset.Missing<>() : new Asset.Failed<>(entry.failure());
        }

        Decoded decoded = null;
        try (read; var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_LOCAL_ROAD_READ)) {
            var file = read.file();
            decoded = key instanceof RoadAssetKey road ? decodeRoad(file.road(road, checkpoint))
                : decode(key, file.transferPath(key, checkpoint), checkpoint);
            checkpoint.run();
            synchronized (this) {
                if (closed || !preload.owns(read)) return retiredAsset();
                var winner = promote(key);
                if (winner != null && winner.decoded() != null) return winner.decoded().acquire(value.apply(winner.decoded()));
                finish(key, new Cached(decoded, null, 0));
                var retained = decoded;
                decoded = null;
                return retained.acquire(value.apply(retained));
            }
        } catch (IOException failure) {
            synchronized (this) {
                if (closed || !preload.owns(read)) return retiredAsset();
                if (failure instanceof ClosedChannelException) failure = preload.readerFailed(read, failure);
            }
            return new Asset.Failed<>(failure);
        } finally {
            if (decoded != null) decoded.close();
        }
    }

    private Cached promote(PathAssetKey key) {
        var bundled = prefetched.remove(key);
        if (bundled == null) return cachedEntry(key);
        var entry = new Cached(bundled, null, 0);
        finish(key, entry);
        return entry;
    }

    private static <T> Asset<T> retiredAsset() {
        return new Asset.Failed<>(new CancellationException("Navigation paths retired"));
    }

    synchronized boolean ready(Set<PathAssetKey> keys) {
        return keys.isEmpty() || preload.preloaded() || keys.stream().anyMatch(this::cached);
    }

    private boolean cached(PathAssetKey key) {
        return cachedEntry(key) != null || prefetched.containsKey(key);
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

    synchronized void request(Set<PathAssetKey> keys, boolean blocking, int tick) {
        if (!present || preload.preloaded()) return;
        downloads.request(keys, blocking, tick, this::cached, this::fail);
        var outgoing = new LinkedHashSet<PathAssetKey>();
        for (var key : keys) {
            if (key instanceof RoadAssetKey.Approach approach)
                outgoing.add(new RoadAssetKey.Outgoing(approach.point(), 0));
        }
        if (!outgoing.isEmpty()) downloads.request(outgoing, false, tick, this::cached, this::fail);
    }

    synchronized void tick(int tick) {
        this.tick = tick;
        downloads.tick(tick, this::install, this::fail);
    }

    synchronized void installDecoded() { downloads.installDecoded(tick, this::install, this::fail); }

    private void install(PathAssetKey key, Decoded value) {
        for (var entry : value.bundled.entrySet()) {
            var child = entry.getKey();
            var cached = cachedEntry(child);
            if (cached != null && cached.failure() == null || prefetched.putIfAbsent(child, entry.getValue()) != null)
                entry.getValue().close();
            if (prefetched.size() > MAX_CHUNKS) prefetched.pollFirstEntry().getValue().close();
        }
        value.bundled = Map.of();
        var redundant = prefetched.remove(key);
        if (redundant != null) redundant.close();
        finish(key, new Cached(value, null, 0));
    }

    synchronized void fragment(NavigationGraphFragmentPayload payload, int tick) {
        if (pagedRoads == (payload.address().road() != null))
            downloads.fragment(payload.address().authored(), payload, tick, this::fail);
    }

    synchronized void readFailed(NavigationTransferAddress address, NavigationAssetException failure, int tick) {
        if (pagedRoads != (address.road() == null))
            downloads.readFailed(address.authored(), address.attempt(), failure, tick, this::fail);
    }

    synchronized void refused(NavigationTransferAddress address, int tick) {
        if (pagedRoads != (address.road() == null)) downloads.refused(address.authored(), address.attempt(), tick);
    }

    private void fail(PathAssetKey key, Throwable failure) {
        if (NavigationAssetException.retryable(failure)) {
            var cached = cachedEntry(key);
            if (cached != null && cached.decoded() != null || prefetched.containsKey(key)) return;
        } else {
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        }
        finish(key, new Cached(null, failure, tick + ClientNavigationDownloads.RETRY_COOLDOWN_TICKS));
    }

    private Decoded decode(PathAssetKey key, byte[] bytes, Runnable checkpoint) throws IOException {
        if (key instanceof RoadAssetKey road) {
            var transfer = PagedNavigationFile.receiveRoadTransfer(header, road, bytes, checkpoint);
            var decoded = decodeRoad(transfer.page());
            if (transfer.bundled().isEmpty()) return decoded;

            decoded.bundled = new LinkedHashMap<>();
            try {
                for (var entry : transfer.bundled().entrySet()) {
                    checkpoint.run();
                    decoded.bundled.put(entry.getKey(), decodeRoad(entry.getValue()));
                }
            } catch (RuntimeException | Error failure) {
                decoded.close();
                throw failure;
            }
            return decoded;
        }
        if (key.equals(CATALOGUE)) {
            var data = PagedNavigationFile.receiveCatalogue(header, bytes, checkpoint);
            return new Decoded(data, null, null, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, data.retainedUnits()));
        }
        var pieces = PagedNavigationFile.receiveChunk(header, key, bytes, checkpoint);
        return new Decoded(null, pieces, null, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, geometryUnits(pieces)));
    }

    private Decoded decodeRoad(RoadIndex.Page data) {
        return new Decoded(null, null, data, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, roadUnits(data)));
    }

    private static long roadUnits(RoadIndex.Page data) {
        return switch (data) {
            case RoadIndex.Geometry(var pieces, var ignored, var corridor) ->
                geometryUnits(pieces) + (corridor == null ? 0 : corridor.retainedUnits());
            case RoadIndex.Spatial(var points, var more) -> 1L + points.size() * 3;
            case RoadIndex.Interior(var entries, var more) -> 1L + entries.size() * 4;
            case RoadIndex.InteriorRange ignored -> 2L;
            case RoadIndex.Outgoing(var routes, var more) -> 1L + routes.size() * 3;
            case RoadIndex.Dependencies(var positions, var more, var lastPieces) -> 1L + positions.size() + lastPieces.size();
            case RoadIndex.Destination destination -> destination.retainedUnits();
            case RoadIndex.Policy policy -> policy.retainedUnits();
            case RoadIndex.Suffix(var costs) -> 1L + costs.size();
            case RoadIndex.EntryJoin ignored -> 8L;
            case RoadIndex.EntryOrigin(var bindings, var ignored) -> 1L + 2L * bindings.size();
            case RoadIndex.Approach _ -> 3L;
            case RoadIndex.Point(var ignored, var gate) -> gate == null ? 3L : 6L;
            default -> 1L;
        };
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
        closed = true;
        downloads.close();
        if (catalogue != null) catalogue.close();
        catalogue = null;
        chunks.values().forEach(Cached::close);
        chunks.clear();
        prefetched.values().forEach(Decoded::close);
        prefetched.clear();
    }
}
