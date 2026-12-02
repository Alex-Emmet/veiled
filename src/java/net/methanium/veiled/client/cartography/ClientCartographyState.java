package net.methanium.veiled.client.cartography;

import static net.methanium.veiled.network.payload.cartography.CartographyManifestPayload.PREVIEW;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.payload.cartography.CartographyManifestPayload;
import net.methanium.veiled.network.payload.cartography.CartographyFragmentPayload;
import net.methanium.veiled.network.payload.cartography.CartographyRequestPayload;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;

public final class ClientCartographyState {
    public enum CartographyState { UNAVAILABLE, LOADING, READY, FAILED }
    private static CartographyManifestPayload manifest;
    private static final ClientCartographyTransfer download = new ClientCartographyTransfer();
    private static final ClientPagedCartography upcoming = new ClientPagedCartography();
    private static long upcomingSequence;
    private static final Map<String, String> lastPages = new HashMap<>();
    private ClientCartographyState() {}

    public static boolean availableFor(UUID match, String dimension) {
        return download.state() == CartographyState.READY && manifest != null && download.book() != null
            && manifest.matchId().equals(match) && manifest.dimension().equals(dimension);
    }
    public static CartographyDefinition previewBook() { return upcoming.scope() == null ? download.book() : upcoming.book(); }
    public static String previewIdentity() {
        var scope = upcoming.scope();
        return scope == null ? legacyIdentity() : scope.document().toString();
    }
    public static boolean previewReady() {
        return upcoming.book() != null || legacyPreview() && download.state() == CartographyState.READY;
    }
    public static CartographyDefinition book() {
        return ClientSpatialState.context() != null ? ClientLiveCartographyState.book() : previewBook();
    }
    public static CartographyState state() {
        if (ClientSpatialState.context() != null) return ClientLiveCartographyState.state();
        if (upcoming.scope() != null) return upcoming.book() == null ? CartographyState.UNAVAILABLE : CartographyState.READY;
        return download.state();
    }
    public static boolean preview() {
        return ClientSpatialState.context() == null && (upcoming.scope() != null || legacyPreview());
    }
    public static boolean viewable(String dimension) {
        if (ClientSpatialState.context() != null) return ClientLiveCartographyState.viewable(dimension);
        return ClientGameState.inGame() ? availableFor(ClientGameState.view().matchId(), dimension) : previewReady();
    }
    public static void retry() {
        if (ClientSpatialState.context() != null) { ClientLiveCartographyState.retry(); return; }
        if (manifest != null && download.state() == CartographyState.FAILED) { download.start(ClientCartographyState::request); }
    }
    public static String lastPage() {
        return ClientSpatialState.context() != null ? ClientLiveCartographyState.lastPage() : lastPages.get(identity());
    }
    public static void lastPage(String id) {
        if (ClientSpatialState.context() != null) ClientLiveCartographyState.lastPage(id);
        else if (book() != null) lastPages.put(identity(), id);
    }
    public static String identity() {
        return ClientSpatialState.context() != null ? ClientLiveCartographyState.identity() : previewIdentity();
    }

    private static String legacyIdentity() {
        return manifest == null ? "" : manifest.matchId() + "/" + manifest.mapId() + "/" + manifest.hash();
    }

    private static boolean legacyPreview() {
        return manifest != null && PREVIEW.equals(manifest.matchId()) && upcomingSequence == 0;
    }

    public static ClientLiveMapViewport openPreviewViewport(Runnable changed) {
        return upcoming.openViewport(changed, scope -> scope.sequence() == upcomingSequence);
    }

    public static void closePreviewViewport(ClientLiveMapViewport viewport) { upcoming.closeViewport(viewport); }

    static boolean receive(LiveMapPagesProtocol.Root payload) {
        var scope = payload.scope();
        if (!PREVIEW.equals(scope.context())) return false;
        if (scope.sequence() <= upcomingSequence) return true;
        clearUpcoming();
        upcomingSequence = scope.sequence();
        try {
            upcoming.install(payload);
        } catch (RuntimeException failure) {
            System.getLogger(ClientCartographyState.class.getName()).log(System.Logger.Level.WARNING,
                "Unable to read upcoming map metadata", failure);
        }
        return true;
    }

    static boolean receive(LiveMapPagesProtocol.Reply payload) {
        if (!PREVIEW.equals(payload.scope().context())) return false;
        upcoming.receive(payload);
        return true;
    }

    static void upcomingUnavailable(long sequence) {
        if (sequence < upcomingSequence) return;
        clearUpcoming();
        upcomingSequence = sequence;
    }

    private static void clearUpcoming() {
        if (upcoming.scope() != null) lastPages.remove(previewIdentity());
        upcoming.clear();
        if (manifest != null && PREVIEW.equals(manifest.matchId())) {
            manifest = null;
            download.clear();
        }
    }

    static void receive(CartographyManifestPayload next) {
        if (PREVIEW.equals(next.matchId()) && upcomingSequence != 0) return;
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
    public static void clear() {
        clearUpcoming();
        upcomingSequence = 0;
        clearActive();
        lastPages.clear();
        net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer.clearTextures();
    }
}
