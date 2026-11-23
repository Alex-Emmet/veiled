package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetAddress;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;

final class ClientPathAssets implements PathGraphAccess, AutoCloseable {
    private static final PathAssetKey CATALOGUE = new PathAssetKey.Catalogue();
    private static final int MAX_OUTSTANDING = 4;
    private static final int MAX_CHUNKS = 64;
    private record Decoded(PathCatalogue catalogue, List<CompiledPathPiece> pieces,
            NavigationAccounting.Charge charge) implements AutoCloseable {
        @Override public void close() { charge.close(); }
    }

    private record Cached(Decoded decoded, Throwable failure) {
        void close() { if (decoded != null) decoded.close(); }
    }

    private final byte[] header;
    private final boolean present;
    private final NavigationAccounting accounting;
    private final ClientNavigationDownloads<PathAssetKey, Decoded> downloads;
    private final LinkedHashMap<PathAssetKey, Cached> chunks = new LinkedHashMap<>(64, .75f, true);
    private Cached catalogue;

    ClientPathAssets(NavigationManifestPayload manifest, byte[] header, NavigationAccounting accounting,
            WorldIoExecutor worker) throws IOException {
        this.header = header;
        this.accounting = accounting;
        present = PagedNavigationFile.hasPaths(header);
        downloads = new ClientNavigationDownloads<>(manifest, accounting, worker, MAX_OUTSTANDING,
            PathAssetAddress::encode, this::decode, Decoded::close);
    }

    @Override public boolean hasCatalogue() { return present; }

    @Override public synchronized Asset<PathCatalogue> catalogue() {
        if (catalogue == null) return new Asset.Missing<>();
        if (catalogue.failure() != null) return new Asset.Failed<>(catalogue.failure());
        return new Asset.Available<>(catalogue.decoded().catalogue());
    }

    @Override public synchronized Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) {
        var chunk = chunks.get(key);
        if (chunk == null) return new Asset.Missing<>();
        if (chunk.failure() != null) return new Asset.Failed<>(chunk.failure());
        return new Asset.Available<>(chunk.decoded().pieces());
    }

    synchronized boolean ready(Set<PathAssetKey> keys) {
        return keys.isEmpty() || keys.stream().anyMatch(this::cached);
    }

    private boolean cached(PathAssetKey key) {
        return key.equals(CATALOGUE) ? catalogue != null : chunks.containsKey(key);
    }

    synchronized void request(Set<PathAssetKey> keys, int tick) {
        if (present) downloads.request(keys, tick, this::cached, this::fail);
    }

    synchronized void tick(int tick) {
        downloads.tick(tick, (key, value) -> finish(key, new Cached(value, null)), this::fail);
    }

    synchronized void fragment(NavigationGraphFragmentPayload payload, int tick) {
        downloads.fragment(PathAssetAddress.decode(payload.page()), payload, tick, this::fail);
    }

    private void fail(PathAssetKey key, Throwable failure) {
        ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        finish(key, new Cached(null, failure));
    }

    private Decoded decode(PathAssetKey key, byte[] bytes, Runnable checkpoint) throws IOException {
        if (key.equals(CATALOGUE)) {
            var data = PagedNavigationFile.receiveCatalogue(header, bytes, checkpoint);
            return new Decoded(data, null, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, data.retainedUnits()));
        }
        var pieces = PagedNavigationFile.receiveChunk(header, key, bytes, checkpoint);
        long units = pieces.stream().mapToLong(piece -> 1L + piece.passage().size() + piece.portals().size()).sum();
        return new Decoded(null, pieces, accounting.retain(NavigationAccounting.Kind.PATH_UNITS, units));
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
