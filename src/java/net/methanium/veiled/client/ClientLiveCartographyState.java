package net.methanium.veiled.client;

import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.methanium.veiled.network.CartographyFragmentAssembler;
import net.methanium.veiled.network.payload.spatial.*;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.client.ClientCartographyState.CartographyState;

public final class ClientLiveCartographyState {
    private static LiveCartographyManifestPayload manifest;
    private static CartographyFragmentAssembler transfer;
    private static CartographyFragmentAssembler decoding;
    private static CartographyDefinition book;
    private static CartographyState state = CartographyState.UNAVAILABLE;
    private static int retries;
    private static long retryAt;
    private static final java.util.Map<String, String> lastPages = new java.util.HashMap<>();
    private ClientLiveCartographyState() {}
    public static CartographyDefinition book() { return book; }
    public static CartographyState state() { return state; }
    public static String identity() { return manifest == null ? "" : manifest.contextId() + "/" + manifest.sequence() + "/" + manifest.hash(); }
    public static String lastPage() { return lastPages.get(identity()); }
    public static void lastPage(String id) { lastPages.put(identity(), id); }
    public static boolean viewable(String dimension) {
        return state == CartographyState.READY && manifest != null && current(manifest) && manifest.dimension().equals(dimension);
    }
    private static boolean current(LiveCartographyManifestPayload value) {
        return ClientSpatialState.matches(new SpatialContextId(value.contextId()), value.sequence());
    }
    static void receive(LiveCartographyManifestPayload next) {
        if (!current(next)) return;
        var context = ClientSpatialState.context();
        if (!context.dimension().equals(next.dimension()) || !context.mapId().equals(next.mapId()) || context.metadataRevision() != next.metadataRevision()) return;
        if (next.equals(manifest)) return;
        clear(); manifest = next; state = CartographyState.LOADING; retries = 0; request();
    }
    public static void retry() {
        if (manifest != null && state == CartographyState.FAILED) { state = CartographyState.LOADING; retries = 0; request(); }
    }
    private static void request() {
        if (manifest == null || !current(manifest)) return;
        transfer = new CartographyFragmentAssembler(manifest.hash(), manifest.length(), manifest.fragments());
        retryAt = System.nanoTime() + 20_000_000_000L; retries++;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new LiveCartographyRequestPayload(manifest.contextId(), manifest.sequence(), manifest.hash()));
    }
    static void tick() {
        if (state == CartographyState.LOADING && decoding == null && System.nanoTime() >= retryAt) {
            if (retries < 3) request(); else { state = CartographyState.FAILED; transfer = null; }
        }
    }
    static void fragment(LiveCartographyFragmentPayload payload) {
        if (manifest == null || transfer == null || state != CartographyState.LOADING || !current(manifest)
                || !manifest.contextId().equals(payload.contextId()) || manifest.sequence() != payload.sequence() || !manifest.hash().equals(payload.hash())) return;
        try {
            if (!transfer.accept(payload.index(), payload.bytes())) return;
            var completed = transfer; transfer = null; decoding = completed;
            var captured = manifest; long epoch = ClientSpatialState.connectionEpoch();
            ClientCartographyNetworking.decodeCompleted(completed, (decoded, failure) -> {
                if (manifest != captured || decoding != completed || !current(captured) || epoch != ClientSpatialState.connectionEpoch()) return;
                decoding = null;
                if (failure != null) { retryAt = 0; return; }
                book = decoded; state = CartographyState.READY;
            });
        } catch (RuntimeException failure) { transfer = null; retryAt = 0; }
    }
    public static void clear() {
        ClientMapAnnotations.clear(); manifest = null; book = null; transfer = null; decoding = null; state = CartographyState.UNAVAILABLE;
    }
    public static void disconnected() { clear(); lastPages.clear(); }
}
