package net.methanium.veiled.client.cartography;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.methanium.veiled.client.cartography.ClientCartographyState.CartographyState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.network.payload.spatial.LiveCartographyManifestPayload;
import net.methanium.veiled.network.payload.spatial.LiveCartographyFragmentPayload;
import net.methanium.veiled.network.payload.spatial.LiveCartographyRequestPayload;
import net.methanium.veiled.spatial.SpatialContextId;

public final class ClientLiveCartographyState {
    private static final int MAX_READING_DOCUMENTS = 32;
    private record ReadingKey(String mapId, String contentHash) {}
    public record ReadingView(MapPoint center, double relativeScale) {}
    private static final class ReadingPreferences {
        String lastPage;
        final Map<String, ReadingView> views = new HashMap<>();
    }
    private static LiveCartographyManifestPayload manifest;
    private static final ClientCartographyTransfer download = new ClientCartographyTransfer();
    private static final LinkedHashMap<ReadingKey, ReadingPreferences> reading = new LinkedHashMap<>(16, 0.75f, true);
    private ClientLiveCartographyState() {}
    public static CartographyDefinition book() { return download.book(); }
    public static CartographyState state() { return download.state(); }
    public static String identity() { return manifest == null ? "" : manifest.contextId() + "/" + manifest.sequence() + "/" + manifest.hash(); }
    public static String lastPage() {
        var preferences = readingPreferences(false);
        return preferences == null ? null : preferences.lastPage;
    }
    public static void lastPage(String id) {
        if (book() == null || book().page(id) == null) return;
        var preferences = readingPreferences(true);
        if (preferences != null) preferences.lastPage = id;
    }
    public static ReadingView readingView(String identity, String pageId) {
        if (!identity.equals(identity()) || book() == null || book().page(pageId) == null) return null;
        var preferences = readingPreferences(false);
        return preferences == null ? null : preferences.views.get(pageId);
    }
    public static void readingView(String identity, String pageId, ReadingView view) {
        if (!identity.equals(identity()) || book() == null) return;
        var page = book().page(pageId);
        if (page == null) return;
        var preferences = readingPreferences(true);
        if (preferences == null) return;
        var center = new MapPoint(Math.clamp(view.center().x(), 0, page.width()), Math.clamp(view.center().y(), 0, page.height()));
        preferences.views.put(pageId, new ReadingView(center, view.relativeScale()));
    }
    private static ReadingPreferences readingPreferences(boolean create) {
        if (manifest == null || !current(manifest)) return null;
        var key = new ReadingKey(manifest.mapId(), manifest.hash());
        if (!create) return reading.get(key);
        var preferences = reading.computeIfAbsent(key, ignored -> new ReadingPreferences());
        if (reading.size() > MAX_READING_DOCUMENTS) reading.pollFirstEntry();
        return preferences;
    }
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
    public static void disconnected() { clear(); reading.clear(); }
}
