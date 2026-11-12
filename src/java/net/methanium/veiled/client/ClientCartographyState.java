package net.methanium.veiled.client;

import java.util.*;
import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.methanium.veiled.network.CartographyFragmentAssembler;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.payload.setup.*;

public final class ClientCartographyState {
    public enum CartographyState { UNAVAILABLE, LOADING, READY, FAILED }
    private static CartographyManifestPayload manifest;
    private static CartographyDefinition book;
    private static CartographyState state = CartographyState.UNAVAILABLE;
    private static CartographyFragmentAssembler transfer;
    private static CartographyFragmentAssembler decoding;
    private static final Map<String, String> lastPages = new HashMap<>();
    private static int retries;
    private static long retryAt;
    private ClientCartographyState() {}

    public static boolean availableFor(UUID match, String dimension) {
        return state == CartographyState.READY && manifest != null && book != null
            && manifest.matchId().equals(match) && manifest.dimension().equals(dimension);
    }
    public static CartographyDefinition previewBook() { return book; }
    public static String previewIdentity() { return manifest == null ? "" : manifest.matchId() + "/" + manifest.mapId() + "/" + manifest.hash(); }
    public static boolean previewReady() { return manifest != null && manifest.matchId().equals(CartographyManifestPayload.PREVIEW) && state == CartographyState.READY; }
    public static CartographyDefinition book() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.book() : book; }
    public static CartographyState state() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.state() : state; }
    public static boolean preview() { return ClientSpatialState.context() == null && manifest != null && manifest.matchId().equals(CartographyManifestPayload.PREVIEW); }
    public static boolean viewable(String dimension) {
        if (ClientSpatialState.context() != null) return ClientLiveCartographyState.viewable(dimension);
        return state == CartographyState.READY && book != null && (preview() && !ClientGameState.inGame()
            || ClientGameState.inGame() && availableFor(ClientGameState.view().matchId(), dimension));
    }
    public static void retry() {
        if (ClientSpatialState.context() != null) { ClientLiveCartographyState.retry(); return; }
        if (manifest != null && state == CartographyState.FAILED) { state = CartographyState.LOADING; retries = 0; request(); }
    }
    public static String lastPage() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.lastPage() : manifest == null ? null : lastPages.get(identity()); }
    public static void lastPage(String id) { if (ClientSpatialState.context() != null) ClientLiveCartographyState.lastPage(id); else if (manifest != null) lastPages.put(identity(), id); }
    public static String identity() { return ClientSpatialState.context() != null ? ClientLiveCartographyState.identity() : manifest == null ? "" : manifest.matchId() + "/" + manifest.mapId() + "/" + manifest.hash(); }

    static void receive(CartographyManifestPayload next) {
        if (net.methanium.veiled.client.hud.ClientUiState.matchEnded(next.matchId())) return;
        if (next.equals(manifest) && state == CartographyState.READY) return;
        clearActive(); manifest = next; state = CartographyState.LOADING; retries = 0; request();
    }
    private static void request() {
        transfer = new CartographyFragmentAssembler(manifest.hash(), manifest.length(), manifest.fragments());
        retryAt = System.nanoTime() + 20_000_000_000L; retries++;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new CartographyRequestPayload(manifest.matchId(), manifest.hash()));
    }
    static void tick() {
        if (state == CartographyState.LOADING && decoding == null && System.nanoTime() >= retryAt) {
            if (retries < 3) request(); else { state = CartographyState.FAILED; transfer = null; }
        }
    }
    static void fragment(CartographyFragmentPayload payload) {
        if (state != CartographyState.LOADING || transfer == null || manifest == null
                || !manifest.matchId().equals(payload.matchId()) || !manifest.hash().equals(payload.hash())) return;
        try {
            if (!transfer.accept(payload.index(), payload.bytes())) return;
            var completed = transfer; transfer = null; decoding = completed;
            var current = manifest;
            ClientCartographyNetworking.decodeCompleted(completed, (decoded, failure) -> {
                if (manifest != current || decoding != completed) return;
                decoding = null;
                if (failure != null) { retryAt = 0; return; }
                book = decoded; state = CartographyState.READY;
            });
        } catch (RuntimeException failure) { transfer = null; retryAt = 0; }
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
        manifest = null; book = null; transfer = null; decoding = null; state = CartographyState.UNAVAILABLE;
        var client = net.minecraft.client.Minecraft.getInstance();
        if (ClientSpatialState.context() == null && client != null && client.gui.screen() instanceof net.methanium.veiled.client.screen.MapViewerScreen) client.gui.setScreen(null);
    }
    public static void clear() { clearActive(); lastPages.clear(); net.methanium.veiled.client.screen.MapCanvasRenderer.clearTextures(); }
}
