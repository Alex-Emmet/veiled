package net.methanium.veiled.client.cartography;

import net.methanium.veiled.client.cartography.ClientCartographyState.CartographyState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.payload.spatial.LiveCartographyManifestPayload;
import net.methanium.veiled.network.payload.spatial.LiveCartographyFragmentPayload;
import net.methanium.veiled.network.payload.spatial.LiveCartographyRequestPayload;
import net.methanium.veiled.spatial.SpatialContextId;

public final class ClientLiveCartographyState {
    private static LiveCartographyManifestPayload manifest;
    private static final ClientCartographyTransfer download = new ClientCartographyTransfer();
    private static final java.util.Map<String, String> lastPages = new java.util.HashMap<>();
    private ClientLiveCartographyState() {}
    public static CartographyDefinition book() { return download.book(); }
    public static CartographyState state() { return download.state(); }
    public static String identity() { return manifest == null ? "" : manifest.contextId() + "/" + manifest.sequence() + "/" + manifest.hash(); }
    public static String lastPage() { return lastPages.get(identity()); }
    public static void lastPage(String id) { lastPages.put(identity(), id); }
    public static boolean viewable(String dimension) {
        return download.state() == CartographyState.READY && manifest != null && current(manifest) && manifest.dimension().equals(dimension);
    }
    private static boolean current(LiveCartographyManifestPayload value) {
        return ClientSpatialState.matches(new SpatialContextId(value.contextId()), value.sequence());
    }
    static void receive(LiveCartographyManifestPayload next) {
        if (!current(next)) return;
        var context = ClientSpatialState.context();
        if (!context.dimension().equals(next.dimension()) || !context.mapId().equals(next.mapId()) || context.metadataRevision() != next.metadataRevision()) return;
        if (next.equals(manifest)) return;
        clear(); manifest = next; download.start(ClientLiveCartographyState::request);
    }
    public static void retry() {
        if (manifest != null && download.state() == CartographyState.FAILED) { download.start(ClientLiveCartographyState::request); }
    }
    private static void request() {
        if (manifest == null || !current(manifest)) return;
        download.requested(manifest.hash(), manifest.length(), manifest.fragments());
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new LiveCartographyRequestPayload(manifest.contextId(), manifest.sequence(), manifest.hash()));
    }
    static void tick() { download.tick(ClientLiveCartographyState::request); }
    static void fragment(LiveCartographyFragmentPayload payload) {
        if (manifest == null || !current(manifest) || !manifest.contextId().equals(payload.contextId())
                || manifest.sequence() != payload.sequence() || !manifest.hash().equals(payload.hash())) return;
        var captured = manifest;
        long epoch = ClientSpatialState.connectionEpoch();
        download.fragment(payload.index(), payload.bytes(), () -> manifest == captured
            && current(captured) && epoch == ClientSpatialState.connectionEpoch());
    }
    public static void clear() {
        ClientMapAnnotations.clear(); manifest = null; download.clear();
    }
    public static void disconnected() { clear(); lastPages.clear(); }
}
