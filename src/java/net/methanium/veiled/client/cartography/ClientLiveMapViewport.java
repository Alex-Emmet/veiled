package net.methanium.veiled.client.cartography;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.render.MapRasterPages;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.*;
import net.minecraft.client.Minecraft;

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

    private final Scope scope;
    private final CartographyDefinition document;
    private final Map<String, Integer> outgoing;
    private final Runnable widgetsChanged;
    private final BooleanSupplier current;
    private final UUID view = UUID.randomUUID();
    private final LinkedHashMap<RasterKey, RasterValue> raster = new LinkedHashMap<>(32, 0.75f, true);
    private final ArrayList<MapElement> labels = new ArrayList<>();
    private final ArrayList<MapHotspot> hotspots = new ArrayList<>();

    private String page;
    private MapRasterPages.Window rasterWindow;
    private List<RasterPageAddress> visibleRaster = List.of();
    private int nextRaster;
    private long rasterBytes;
    private Overlay overlay;
    private MapPage projected;
    private int overlayOffset = -1;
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
        this.document = document.book();
        outgoing = document.outgoing();
        this.widgetsChanged = widgetsChanged;
        this.current = current;
    }

    public void select(String pageId) {
        if (pageId.equals(page) || document.page(pageId) == null) return;
        advance();
        page = pageId;
        resetOverlay(null);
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
        var viewport = new Overlay(
            alignDown(top.x(), header.width()), alignDown(top.y(), header.height()),
            alignUp(bottom.x(), header.width()), alignUp(bottom.y(), header.height()), transform.scale(), 0);
        if (next.equals(rasterWindow) && viewport.equals(overlay)) return;

        advance();
        if (!next.equals(rasterWindow)) {
            rasterWindow = next;
            visibleRaster = next.positions();
            nextRaster = 0;
        }
        if (!viewport.equals(overlay)) resetOverlay(viewport);
    }

    private static int alignDown(double coordinate, int maximum) {
        return (int) Math.floor(Math.clamp(coordinate, 0, maximum) / PixelTile.SIZE) * PixelTile.SIZE;
    }

    private static int alignUp(double coordinate, int maximum) {
        return Math.clamp((int) Math.ceil(Math.clamp(coordinate, 0, maximum) / PixelTile.SIZE) * PixelTile.SIZE, 0, maximum);
    }

    private void resetOverlay(Overlay next) {
        overlay = next;
        overlayOffset = next == null ? -1 : 0;
        labels.clear();
        hotspots.clear();
        if (projected != null) MapCanvasRenderer.releaseOverlays(projected);
        projected = null;
    }

    public MapPage projected(MapPage header) {
        return header.id().equals(page) && projected != null ? projected : header;
    }

    public PixelTile tile(RasterPageAddress position) {
        var value = raster.get(new RasterKey(page, position));
        return value == null ? null : value.tile();
    }

    public int outgoingConnections(MapPage page) {
        return outgoing.getOrDefault(page.id(), 0);
    }

    public CartographyPages.ConnectionWindow connections(String pageId, int offset, int limit) {
        select(pageId);
        var query = new Connections(Math.min(offset, CartographyLimits.PAGES * CartographyLimits.HOTSPOTS),
            Math.min(limit, LiveMapPagesProtocol.MAX_CONNECTIONS));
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
        if (pending != null) cancelPending();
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
                || generation != reply.generation() || request.serial() != reply.serial() || !current.getAsBoolean()) return;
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
            case Raster raster -> LiveMapPagesCodec.readRaster(bytes, raster);
            case Overlay overlay -> LiveMapPagesCodec.readOverlays(bytes, overlay.offset());
            case Connections connection -> LiveMapPagesCodec.readConnections(bytes, connection.limit());
            case Location ignored -> LiveMapPagesCodec.readLocation(bytes);
            case Diagnostics ignored -> new CartographyValidationCache.Result(CartographyValidationCache.Status.READY,
                LiveMapPagesCodec.readDiagnostics(bytes));
        };
    }

    private void accept(Query query, Object decoded) {
        switch (query) {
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
                if (values.hotspots().isEmpty() && values.labels().isEmpty()) return;
                if (labels.size() + values.labels().size() > CartographyLimits.ELEMENTS
                        || hotspots.size() + values.hotspots().size() > CartographyLimits.HOTSPOTS) {
                    overlayOffset = -1;
                    return;
                }
                labels.addAll(values.labels());
                hotspots.addAll(values.hotspots());
                var header = document.page(page);
                if (projected != null) MapCanvasRenderer.releaseOverlays(projected);
                projected = new MapPage(header.id(), header.displayName(), header.width(), header.height(), header.projection(),
                    new MapDrawing(header.drawing().pixels(), labels), hotspots, List.of());
            }
            case Connections window -> {
                if (!window.equals(connections)) return;
                var values = (CartographyPages.ConnectionWindow) decoded;
                if (values.rows().stream().anyMatch(link -> document.page(link.pageId()) == null)) return;
                connectionWindow = values;
                widgetsChanged.run();
            }
            case Location ignored -> {
                var value = (LiveMapPagesCodec.Location) decoded;
                if (document.page(value.selectedPage()) == null) return;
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
        resetOverlay(null);
    }
}
