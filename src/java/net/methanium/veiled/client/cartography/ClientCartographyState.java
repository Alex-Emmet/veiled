package net.methanium.veiled.client.cartography;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.payload.cartography.CartographyManifestPayload;
import net.methanium.veiled.network.payload.cartography.CartographyFragmentPayload;
import net.methanium.veiled.network.payload.cartography.CartographyRequestPayload;

public final class ClientCartographyState {
    public enum CartographyState { UNAVAILABLE, LOADING, READY, FAILED }
    private static CartographyManifestPayload manifest;
    private static final ClientCartographyTransfer download = new ClientCartographyTransfer();
    private static final Map<String, String> lastPages = new HashMap<>();
    private ClientCartographyState() {}

    public static boolean availableFor(UUID match, String dimension) {
        return download.state() == CartographyState.READY && manifest != null && download.book() != null
            && manifest.matchId().equals(match) && manifest.dimension().equals(dimension);
    }
    public static CartographyDefinition previewBook() { return download.book(); }
    public static String previewIdentity() { return manifest == null ? "" : manifest.matchId() + "/" + manifest.mapId() + "/" + manifest.hash(); }
    public static boolean previewReady() { return manifest != null && manifest.matchId().equals(CartographyManifestPayload.PREVIEW) && download.state() == CartographyState.READY; }
    public static CartographyDefinition book() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.book() : download.book(); }
    public static CartographyState state() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.state() : download.state(); }
    public static boolean preview() { return ClientSpatialState.context() == null && manifest != null && manifest.matchId().equals(CartographyManifestPayload.PREVIEW); }
    public static boolean viewable(String dimension) {
        if (ClientSpatialState.context() != null) return ClientLiveCartographyState.viewable(dimension);
        return download.state() == CartographyState.READY && download.book() != null && (preview() && !ClientGameState.inGame()
            || ClientGameState.inGame() && availableFor(ClientGameState.view().matchId(), dimension));
    }
    public static void retry() {
        if (ClientSpatialState.context() != null) { ClientLiveCartographyState.retry(); return; }
        if (manifest != null && download.state() == CartographyState.FAILED) { download.start(ClientCartographyState::request); }
    }
    public static String lastPage() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.lastPage() : manifest == null ? null : lastPages.get(identity()); }
    public static void lastPage(String id) { if (ClientSpatialState.context() != null) ClientLiveCartographyState.lastPage(id); else if (manifest != null) lastPages.put(identity(), id); }
    public static String identity() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.identity() : manifest == null ? "" : manifest.matchId() + "/" + manifest.mapId() + "/" + manifest.hash(); }

    static void receive(CartographyManifestPayload next) {
        if (net.methanium.veiled.client.hud.ClientUiState.matchEnded(next.matchId())) return;
        if (next.equals(manifest) && download.state() == CartographyState.READY) return;
        clearActive(); manifest = next; download.start(ClientCartographyState::request);
    }
    private static void request() {
        download.requested(manifest.hash(), manifest.length(), manifest.fragments());
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new CartographyRequestPayload(manifest.matchId(), manifest.hash()));
    }
    static void tick() { download.tick(ClientCartographyState::request); }
    static void fragment(CartographyFragmentPayload payload) {
        if (manifest == null || !manifest.matchId().equals(payload.matchId()) || !manifest.hash().equals(payload.hash())) return;
        var captured = manifest;
        download.fragment(payload.index(), payload.bytes(), () -> manifest == captured);
    }
    public static void reconcile(UUID match) {
        if (manifest != null && !manifest.matchId().equals(CartographyManifestPayload.PREVIEW) && !manifest.matchId().equals(match)) clearActive();
    }
    public static void ended(UUID match) {
        if (manifest != null && manifest.matchId().equals(match)) clearActive();
    }
    static void unavailable(UUID match) {
        if (manifest != null && !manifest.matchId().equals(match)) return;
        if (ClientGameState.view() != null && !ClientGameState.view().matchId().equals(match)) return;
        clearActive();
    }
    public static void clearActive() {
        if (ClientSpatialState.context() == null) ClientMapAnnotations.clear();
        manifest = null; download.clear();
        var client = net.minecraft.client.Minecraft.getInstance();
        if (ClientSpatialState.context() == null && client != null && client.gui.screen() instanceof net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen) client.gui.setScreen(null);
    }
    public static void clear() { clearActive(); lastPages.clear(); net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer.clearTextures(); }
}
