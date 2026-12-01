package net.methanium.veiled.client.cartography;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.render.MapHotspotOutlines;
import net.methanium.veiled.client.screen.cartography.render.MapLabelLayout;
import net.methanium.veiled.client.screen.cartography.render.MapRasterPages;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderRow;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderWindow;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.locale.Language;
import net.minecraft.server.packs.resources.ResourceManager;

public final class ClientLiveMapViewport implements AutoCloseable {
    private static final long MAX_RASTER_BYTES = 16L * 1024 * 1024;
    private static final int MAX_RASTER_PAGES = 4096;
    private static final int REQUEST_TIMEOUT = 60;
    private static final CartographyValidationCache.Result DIAGNOSTICS_PENDING =
        new CartographyValidationCache.Result(CartographyValidationCache.Status.PENDING, Set.of());

    private record RasterKey(String page, RasterPageAddress position) {}
    private record PlayerSample(int x, int y, int z) {}
    private record RasterValue(PixelTile tile) {
        long bytes() { return 128L + (tile == null ? 0 : tile.encodedBytes()); }
    }

    private record OverlayViewport(MapCanvasTransform transform, UiRect bounds, MapPoint top, MapPoint bottom, Font font,
            Language language, ResourceManager resources) {
        boolean visible(MapElement.Label label) {
            return MapLabelLayout.visible(label, top, bottom, transform.scale(), font.width(label.text()), font.lineHeight);
        }
    }

    private static final class HotspotSearch {
        final MapPoint point;
        int offset;
        int readyAt;
        MapHotspot best;
        Consumer<MapHotspot> activate;

        HotspotSearch(MapPoint point, int readyAt) {
            this.point = point;
            this.readyAt = readyAt;
        }
    }

    private final Scope scope;
    private final ClientLiveMapHeaders headers;
    private final Runnable widgetsChanged;
    private final BooleanSupplier current;
    private final UUID view = UUID.randomUUID();
    private final LinkedHashMap<RasterKey, RasterValue> raster = new LinkedHashMap<>(32, 0.75f, true);
    private final LiveViewportOverlays overlayRows = new LiveViewportOverlays();

    private String page;
    private MapPage selectedHeader;
    private int selectedOutgoing;
    private MapRasterPages.Window rasterWindow;
    private List<RasterPageAddress> visibleRaster = List.of();
    private int nextRaster;
    private long rasterBytes;
    private Overlay overlay;
    private OverlayViewport overlayViewport;
    private MapHotspotOutlines hotspotOutlines;
    private MapPage projected;
    private int overlayOffset = -1;
    private HotspotSearch hotspotSearch;
    private Connections connections;
    private CartographyPages.ConnectionWindow connectionWindow;
    private CartographyValidationCache.Result diagnostics;
    private boolean diagnose;
    private LiveMapPagesCodec.Location location;
    private boolean locate;
    private PlayerSample locationSample;
    private PlayerSample requestedLocation;
    private int locationTick;
    private int tick;
    private int retryAt;
    private int deadline;
    private long generation = 1;
    private long serial;
    private Request pending;
    private boolean closed;

    ClientLiveMapViewport(Scope scope, LiveMapPagesCodec.RootDocument document, Runnable widgetsChanged, BooleanSupplier current) {
        this.scope = scope;
        headers = new ClientLiveMapHeaders(document);
        this.widgetsChanged = widgetsChanged;
        this.current = current;
    }

    public void select(String pageId) {
        if (pageId.equals(page)) return;
        var header = headers.page(pageId);
        if (header == null) return;
        advance();
        page = pageId;
        selectedHeader = header;
        selectedOutgoing = headers.outgoing(pageId);
        resetOverlay(null, null);
        rasterWindow = null;
        visibleRaster = List.of();
        nextRaster = 0;
        connections = null;
        connectionWindow = null;
        location = null;
        locate = false;
        locationSample = null;
        locationTick = 0;
    }

    public void update(MapPage header, MapCanvasTransform transform, UiRect bounds) {
        select(header.id());
        var top = transform.toCanvas(bounds.left(), bounds.top());
        var bottom = transform.toCanvas(bounds.right(), bounds.bottom());
        var rasterTop = new MapPoint(Math.max(0, top.x()), Math.max(0, top.y()));
        var rasterBottom = new MapPoint(Math.min(header.width(), bottom.x()), Math.min(header.height(), bottom.y()));
        var next = MapRasterPages.window(rasterTop, rasterBottom, transform.scale());
        double handles = 3 / transform.scale();
        var viewport = new Overlay(
            alignDown(top.x() - handles, header.width()), alignDown(top.y() - handles, header.height()),
            alignUp(bottom.x() + handles, header.width()), alignUp(bottom.y() + handles, header.height()), transform.scale(), 0);
        var client = Minecraft.getInstance();
        var view = new OverlayViewport(transform, bounds, top, bottom, client.font, Language.getInstance(), client.getResourceManager());
        boolean changedOverlay = !viewport.equals(overlay) || !view.equals(overlayViewport);
        if (next.equals(rasterWindow) && !changedOverlay) return;

        advance();
        if (!next.equals(rasterWindow)) {
            rasterWindow = next;
            visibleRaster = next.positions();
            nextRaster = 0;
        }
        if (changedOverlay) resetOverlay(viewport, view);
    }

    private static int alignDown(double coordinate, int maximum) {
        return (int) Math.floor(Math.clamp(coordinate, 0, maximum) / PixelTile.SIZE) * PixelTile.SIZE;
    }

    private static int alignUp(double coordinate, int maximum) {
        return Math.clamp((int) Math.ceil(Math.clamp(coordinate, 0, maximum) / PixelTile.SIZE) * PixelTile.SIZE, 0, maximum);
    }

    private void resetOverlay(Overlay next, OverlayViewport viewport) {
        overlay = next;
        overlayViewport = viewport;
        overlayOffset = next == null ? -1 : 0;
        overlayRows.clear();
        hotspotSearch = null;
        if (hotspotOutlines != null) hotspotOutlines.close();
        hotspotOutlines = viewport == null ? null : new MapHotspotOutlines(
            viewport.transform(), viewport.bounds(), selectedHeader.width(), selectedHeader.height());
        if (projected != null) MapCanvasRenderer.releaseOverlays(projected);
        projected = null;
    }

    public MapPage projected(MapPage header) {
        return header.id().equals(page) && projected != null ? projected : header;
    }

    public MapHotspotOutlines hotspotOutlines() { return hotspotOutlines; }

    public MapHotspot hoverHotspot(MapPoint point) {
        if (hotspotsComplete()) return MapPolygons.hit(overlayRows.hotspots(), point);
        if (hotspotSearch != null && hotspotSearch.point.equals(point) && hotspotSearch.offset == -1)
            return hotspotSearch.best;
        if (overlayRows.omittedHotspots() && (hotspotSearch == null || hotspotSearch.activate == null)) {
            if (hotspotSearch == null || !hotspotSearch.point.equals(point)) hotspotSearch = new HotspotSearch(point, tick + 2);
            return null;
        }
        return MapPolygons.hit(overlayRows.hotspots(), point);
    }

    public boolean activateHotspot(MapPoint point, Consumer<MapHotspot> activate) {
        if (hotspotsComplete() || hotspotSearch != null && hotspotSearch.point.equals(point) && hotspotSearch.offset == -1) {
            var hit = hoverHotspot(point);
            if (hit == null) return false;
            activate.accept(hit);
            return true;
        }
        if (hotspotSearch == null || !hotspotSearch.point.equals(point)) hotspotSearch = new HotspotSearch(point, tick);
        hotspotSearch.readyAt = tick;
        hotspotSearch.activate = activate;
        return false;
    }

    public void cancelHotspotActivation() {
        if (hotspotSearch != null && hotspotSearch.activate != null) hotspotSearch = null;
    }

    private boolean hotspotsComplete() {
        return overlay != null && overlayOffset == -1 && !overlayRows.omittedHotspots();
    }

    public PixelTile tile(RasterPageAddress position) {
        var value = raster.get(new RasterKey(page, position));
        return value == null ? null : value.tile();
    }

    public int outgoingConnections(MapPage page) {
        return page.id().equals(this.page) ? selectedOutgoing : headers.outgoing(page.id());
    }

    public int pageCount() { return headers.total(); }
    public MapPage header(String id) { return id != null && id.equals(page) ? selectedHeader : headers.page(id); }
    public boolean missingHeader(String id) { return headers.missing(id); }
    public void requestHeader(String id) { headers.request(id); }
    public HeaderWindow pageHeaders(String search, int offset, int visible) { return headers.window(search, offset, visible); }

    public CartographyPages.ConnectionWindow connections(String pageId, int offset, int limit) {
        select(pageId);
        var query = new Connections(offset, Math.min(limit, LiveMapPagesProtocol.MAX_CONNECTIONS));
        if (!query.equals(connections)) {
            if (connectionWindow == null || query.offset() != connectionWindow.offset() || query.limit() != connections.limit()) {
                connectionWindow = null;
            }
            connections = query;
        }
        return connectionWindow;
    }

    public CartographyValidationCache.Result diagnostics() {
        diagnose = true;
        return diagnostics == null ? DIAGNOSTICS_PENDING : diagnostics;
    }

    public LiveMapPagesCodec.Location location(String pageId) {
        select(pageId);
        if (location == null || tick - locationTick >= 4 && !Objects.equals(locationSample, playerSample())) locate = true;
        return location;
    }

    private static PlayerSample playerSample() {
        var player = Minecraft.getInstance().player;
        if (player == null) return null;
        return new PlayerSample((int) Math.floor(player.getX() * 8), (int) Math.floor(player.getY() * 8),
            (int) Math.floor(player.getZ() * 8));
    }

    private void advance() {
        generation++;
        if (pending != null && !(pending.query() instanceof Header) && !(pending.query() instanceof Headers)) cancelPending();
    }

    private void cancelPending() {
        if (ClientPlayNetworking.canSend(Cancel.TYPE)) {
            ClientPlayNetworking.send(new Cancel(scope, view, pending.generation(), pending.serial()));
        }
        pending = null;
    }

    public void tick() {
        if (closed || page == null || !current.getAsBoolean()) return;
        tick++;
        if (pending != null && tick >= deadline) cancelPending();
        if (pending != null || tick < retryAt || !ClientPlayNetworking.canSend(Request.TYPE)) return;
        var query = query();
        if (query == null) return;

        pending = new Request(scope, view, generation, ++serial, page, query);
        if (query instanceof Location) requestedLocation = playerSample();
        deadline = tick + REQUEST_TIMEOUT;
        ClientPlayNetworking.send(pending);
    }

    private Query query() {
        var metadata = headers.next();
        if (metadata != null) return metadata;
        if (hotspotSearch != null && hotspotSearch.offset >= 0 && hotspotSearch.readyAt <= tick)
            return new HotspotHit(hotspotSearch.point, hotspotSearch.offset);
        if (diagnose && diagnostics == null) return new Diagnostics();
        if (locate) return new Location();
        if (connections != null && connectionWindow == null) return connections;

        if (overlayOffset >= 0 && (serial % 2 == 0 || nextRaster >= visibleRaster.size())) {
            return new Overlay(overlay.left(), overlay.top(), overlay.right(), overlay.bottom(), overlay.zoom(), overlayOffset);
        }
        var positions = new ArrayList<RasterPageAddress>(LiveMapPagesProtocol.MAX_TILES);
        for (int i = nextRaster; i < visibleRaster.size() && positions.size() < LiveMapPagesProtocol.MAX_TILES; i++) {
            var position = visibleRaster.get(i);
            if (!raster.containsKey(new RasterKey(page, position))) positions.add(position);
            if (!positions.isEmpty() && position.detail() >= 4) break;
        }
        if (!positions.isEmpty()) return new Raster(positions);
        if (overlayOffset >= 0) {
            return new Overlay(overlay.left(), overlay.top(), overlay.right(), overlay.bottom(), overlay.zoom(), overlayOffset);
        }
        return null;
    }

    void receive(Reply reply) {
        var request = pending;
        if (closed || request == null || !request.scope().equals(reply.scope()) || !view.equals(reply.view())
                || request.generation() != reply.generation() || request.serial() != reply.serial() || !current.getAsBoolean()) return;
        if (reply.length() == 0) {
            pending = null;
            failed(request.query());
            return;
        }
        ClientCartographyNetworking.decodePage(() -> decode(request.query(), reply.bytes()), (decoded, failure) -> {
            if (closed || pending != request || !current.getAsBoolean()) return;
            pending = null;
            if (failure == null) accept(request.query(), decoded);
            else failed(request.query());
        });
    }

    private void failed(Query query) {
        retryAt = tick + 20;
        if (query instanceof Diagnostics) {
            diagnostics = new CartographyValidationCache.Result(CartographyValidationCache.Status.FAILED, Set.of());
            widgetsChanged.run();
        }
    }

    private static Object decode(Query query, byte[] bytes) {
        return switch (query) {
            case Headers ignored -> EditorCartographyPagesCodec.readHeaders(bytes);
            case Header ignored -> EditorCartographyPagesCodec.readHeader(bytes);
            case Raster raster -> LiveMapPagesCodec.readRaster(bytes, raster);
            case Overlay overlay -> LiveMapPagesCodec.readOverlays(bytes, overlay.offset());
            case HotspotHit hit -> LiveMapPagesCodec.readHotspotHit(bytes, hit);
            case Connections connection -> LiveMapPagesCodec.readConnections(bytes, connection.limit());
            case Location ignored -> LiveMapPagesCodec.readLocation(bytes);
            case Diagnostics ignored -> new CartographyValidationCache.Result(CartographyValidationCache.Status.READY,
                LiveMapPagesCodec.readDiagnostics(bytes));
        };
    }

    private void accept(Query query, Object decoded) {
        switch (query) {
            case Headers window -> {
                if (headers.accept(window, (HeaderWindow) decoded)) widgetsChanged.run();
            }
            case Header target -> {
                if (headers.accept(target, (HeaderRow) decoded)) widgetsChanged.run();
            }
            case Raster positions -> {
                var tiles = (List<?>) decoded;
                for (int i = 0; i < tiles.size(); i++) {
                    var key = new RasterKey(page, positions.positions().get(i));
                    var value = new RasterValue((PixelTile) tiles.get(i));
                    var previous = raster.put(key, value);
                    rasterBytes += value.bytes() - (previous == null ? 0 : previous.bytes());
                }
                while (rasterBytes > MAX_RASTER_BYTES || raster.size() > MAX_RASTER_PAGES) {
                    rasterBytes -= raster.pollFirstEntry().getValue().bytes();
                }
                while (nextRaster < visibleRaster.size() && raster.containsKey(new RasterKey(page, visibleRaster.get(nextRaster)))) {
                    nextRaster++;
                }
            }
            case Overlay window -> {
                var values = (LiveMapPagesCodec.Overlays) decoded;
                overlayOffset = values.next();
                if (!overlayRows.accept(values, overlayViewport::visible, hotspot -> hotspotOutlines.add(hotspot.polygon()))) return;
                var header = selectedHeader;
                if (projected != null) MapCanvasRenderer.releaseOverlays(projected);
                projected = new MapPage(header.id(), header.displayName(), header.width(), header.height(), header.projection(),
                    new MapDrawing(header.drawing().pixels(), overlayRows.labels()), List.of(), List.of());
            }
            case HotspotHit queryHit -> {
                var search = hotspotSearch;
                if (search == null || !search.point.equals(queryHit.point()) || search.offset != queryHit.offset()) return;
                var result = (LiveMapPagesCodec.HotspotHit) decoded;
                if (result.hotspot() != null) {
                    search.best = search.best == null ? result.hotspot()
                        : MapPolygons.hit(List.of(search.best, result.hotspot()), search.point);
                }
                search.offset = result.next();
                if (search.offset == -1 && search.activate != null) {
                    var activate = search.activate;
                    search.activate = null;
                    if (search.best != null) activate.accept(search.best);
                }
            }
            case Connections window -> {
                if (!window.equals(connections)) return;
                var values = (CartographyPages.ConnectionWindow) decoded;
                connectionWindow = values;
                widgetsChanged.run();
            }
            case Location ignored -> {
                var value = (LiveMapPagesCodec.Location) decoded;
                location = value;
                locationTick = tick;
                locationSample = requestedLocation;
                locate = false;
            }
            case Diagnostics ignored -> {
                diagnostics = (CartographyValidationCache.Result) decoded;
                widgetsChanged.run();
            }
        }
    }

    @Override public void close() {
        if (closed) return;
        if (pending != null && current.getAsBoolean()) cancelPending();
        closed = true;
        pending = null;
        raster.clear();
        resetOverlay(null, null);
    }
}
