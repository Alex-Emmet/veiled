package net.methanium.veiled.client.cartography;

import java.util.LinkedHashMap;
import net.methanium.veiled.client.cartography.ClientCartographyState.CartographyState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.network.payload.spatial.LiveCartographyManifestPayload;
import net.methanium.veiled.network.payload.spatial.LiveCartographyFragmentPayload;
import net.methanium.veiled.network.payload.spatial.LiveCartographyRequestPayload;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;

public final class ClientLiveCartographyState {
    private static final int MAX_READING_DOCUMENTS = 32;
    private static final int MAX_READING_PAGES = 96;
    private record ReadingKey(String mapId, String contentHash) {}
    public record ReadingView(MapPoint center, double relativeScale) {}
    private static final class ReadingPreferences {
        String lastPage;
        final LinkedHashMap<String, ReadingView> views = new LinkedHashMap<>(16, 0.75f, true);
    }
    private static LiveCartographyManifestPayload manifest;
    private static final ClientPagedCartography pages = new ClientPagedCartography();
    private static final ClientCartographyTransfer download = new ClientCartographyTransfer();
    private static final LinkedHashMap<ReadingKey, ReadingPreferences> reading = new LinkedHashMap<>(16, 0.75f, true);
    private ClientLiveCartographyState() {}
    public static CartographyDefinition book() { return pages.scope() == null ? download.book() : pages.book(); }
    private static MapPage page(String id) {
        if (book() == null) return null;
        return pages.scope() == null ? book().page(id) : pages.page(id);
    }
    public static CartographyState state() {
        return pages.scope() == null ? download.state() : pages.book() == null ? CartographyState.FAILED : CartographyState.READY;
    }
    public static String identity() {
        var scope = pages.scope();
        if (scope != null) return scope.context() + "/" + scope.sequence() + "/" + scope.document();
        return manifest == null ? "" : manifest.contextId() + "/" + manifest.sequence() + "/" + manifest.hash();
    }
    public static String lastPage() {
        var preferences = readingPreferences(false);
        return preferences == null ? null : preferences.lastPage;
    }
    public static void lastPage(String id) {
        if (page(id) == null) return;
        var preferences = readingPreferences(true);
        if (preferences != null) preferences.lastPage = id;
    }
    public static ReadingView readingView(String identity, String pageId) {
        if (!identity.equals(identity()) || page(pageId) == null) return null;
        var preferences = readingPreferences(false);
        return preferences == null ? null : preferences.views.get(pageId);
    }
    public static void readingView(String identity, String pageId, ReadingView view) {
        if (!identity.equals(identity())) return;
        var page = page(pageId);
        if (page == null) return;
        var preferences = readingPreferences(true);
        if (preferences == null) return;
        var center = new MapPoint(Math.clamp(view.center().x(), 0, page.width()), Math.clamp(view.center().y(), 0, page.height()));
        preferences.views.put(pageId, new ReadingView(center, view.relativeScale()));
        if (preferences.views.size() > MAX_READING_PAGES) preferences.views.pollFirstEntry();
    }
    private static ReadingPreferences readingPreferences(boolean create) {
        ReadingKey key;
        var scope = pages.scope();
        if (scope != null && current(scope)) {
            var context = ClientSpatialState.context();
            key = new ReadingKey(context.mapId(), context.metadataRevision() + "/" + context.artifactRevision());
        } else if (manifest != null && current(manifest)) {
            key = new ReadingKey(manifest.mapId(), manifest.hash());
        } else return null;
        if (!create) return reading.get(key);
        var preferences = reading.computeIfAbsent(key, ignored -> new ReadingPreferences());
        if (reading.size() > MAX_READING_DOCUMENTS) reading.pollFirstEntry();
        return preferences;
    }
    public static boolean viewable(String dimension) {
        var scope = pages.scope();
        if (scope != null) return pages.book() != null && current(scope) && ClientSpatialState.context().dimension().equals(dimension);
        return download.state() == CartographyState.READY && manifest != null && current(manifest) && manifest.dimension().equals(dimension);
    }

    public static ClientLiveMapViewport openViewport(Runnable widgetsChanged) {
        return pages.openViewport(widgetsChanged, ClientLiveCartographyState::current);
    }

    public static void closeViewport(ClientLiveMapViewport closed) {
        pages.closeViewport(closed);
    }

    static boolean current(LiveMapPagesProtocol.Scope value) {
        var context = ClientSpatialState.context();
        if (context == null || context.metadataRevision() != value.revision()
                || !ClientSpatialState.matches(new SpatialContextId(value.context()), value.sequence())) return false;
        return switch (context.kind()) {
            case MATCH, PUBLIC_LOBBY, PREVIEW -> true;
            case EDITOR, LOBBY_RECOVERY -> false;
        };
    }

    static void receive(LiveMapPagesProtocol.Root next) {
        if (!current(next.scope()) || next.scope().equals(pages.scope())) return;
        clear();
        try {
            pages.install(next);
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Unable to decode live map metadata", failure);
        }
    }

    static void receive(LiveMapPagesProtocol.Reply reply) {
        pages.receive(reply);
    }
    private static boolean current(LiveCartographyManifestPayload value) {
        return ClientSpatialState.matches(new SpatialContextId(value.contextId()), value.sequence());
    }
    static void receive(LiveCartographyManifestPayload next) {
        if (!current(next)) return;
        var context = ClientSpatialState.context();
        if (context.kind() == SpatialContextKind.MATCH) return;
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
        pages.clear();
        ClientMapAnnotations.clear(); manifest = null; download.clear();
    }
    public static void disconnected() { clear(); reading.clear(); }
}
