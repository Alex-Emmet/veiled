package net.methanium.veiled.client.editor.cartography;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.client.cartography.ClientCartographyNetworking;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Connections;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Graph;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Inbound;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Position;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Regions;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Links;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Categories;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Lookup;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.ObjectKind;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Query;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Reply;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Request;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Viewport;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Overlay;

public final class ClientEditorOverlays {
    public enum Status { LOADING, FOUND, ABSENT, FAILED }
    public record Pinned(Status status, Object value) {}

    private record View(String page, Overlay window) {}
    private record ObjectKey(String page, Lookup query) {}
    private record CategoryKey(String page, Categories query) {}
    private record LinkKey(String page, Links query) {}
    private record ConnectionKey(String page, Connections query) {}
    private record InboundRead(String target, BooleanSupplier current, BiConsumer<List<EditorCartographyQueryCodec.InboundLink>, Throwable> complete,
            List<EditorCartographyQueryCodec.InboundLink> rows) {}


    private final ClientEditorRegions regionReads = new ClientEditorRegions();
    private final List<MapElement> labels = new ArrayList<>();
    private final List<MapHotspot> hotspots = new ArrayList<>();
    private View view;
    private int offset = -1;
    private boolean windowFailed;
    private ObjectKey pin;
    private Pinned pinned;
    private CategoryKey categoryQuery;
    private EditorCartographyQueryCodec.CategoryPage categories;
    private boolean categoriesFailed;
    private long categoryGeneration;
    private String graphPage;
    private Graph graphQuery;
    private EditorCartographyQueryCodec.LinkGraph graph;
    private boolean graphFailed;
    private LinkKey linkQuery;
    private EditorCartographyQueryCodec.LinkPage links;
    private boolean linksFailed;
    private long linkGeneration;
    private InboundRead inbound;
    private ConnectionKey connectionQuery;
    private CartographyPages.ConnectionWindow connections;
    private boolean connectionsFailed;
    private final EditorCartographyReadState<Request> reads = new EditorCartographyReadState<>();
    private MapPage projectedInput;
    private MapPage projected;

    public void clear() {
        cancelInbound();
        regionReads.clear();
        pin = null;
        pinned = null;
        categoryQuery = null;
        categories = null;
        categoriesFailed = false;
        graphPage = null;
        graphQuery = null;
        graph = null;
        graphFailed = false;
        linkQuery = null;
        links = null;
        linksFailed = false;
        closeConnections();
        linkGeneration++;
        update(null);
        resetRequest();
    }

    public void update(ClientEditorRaster.Demand demand) {
        View next = demand == null ? null : new View(demand.page(), window(demand));
        if (Objects.equals(view, next)) return;
        if (reads.pending() != null && reads.pending().query() instanceof Viewport) resetRequest();
        view = next;
        offset = next == null ? -1 : 0;
        windowFailed = false;
        labels.clear();
        hotspots.clear();
        projected = projectedInput = null;
    }

    private static Overlay window(ClientEditorRaster.Demand demand) {
        var bounds = demand.bounds();
        var transform = demand.transform();
        var top = transform.toCanvas(bounds.left(), bounds.top());
        var bottom = transform.toCanvas(bounds.right(), bounds.bottom());
        return new Overlay(align(top.x(), demand.width(), false), align(top.y(), demand.height(), false),
            align(bottom.x(), demand.width(), true), align(bottom.y(), demand.height(), true), transform.scale(), 0);
    }

    private static int align(double coordinate, int limit, boolean upper) {
        double tile = Math.clamp(coordinate, 0, limit) / PixelTile.SIZE;
        return Math.min(limit, (int) (upper ? Math.ceil(tile) : Math.floor(tile)) * PixelTile.SIZE);
    }

    public MapPage projected(MapPage page) {
        if (view == null || !view.page().equals(page.id())) return page;
        if (projectedInput == page) return projected;
        projectedInput = page;
        projected = new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(),
            new MapDrawing(page.drawing().pixels(), labels), hotspots, page.worldRegions());
        return projected;
    }

    public boolean ready(String pageId) {
        return view != null && view.page().equals(pageId) && offset < 0 && !windowFailed;
    }

    public Pinned pin(String pageId, ObjectKind kind, String id) {
        var wanted = new ObjectKey(pageId, new Lookup(kind, id));
        if (!wanted.equals(pin)) {
            pin = wanted;
            pinned = new Pinned(Status.LOADING, null);
            if (inbound == null) resetRequest();
        }
        if (pinned.status() == Status.LOADING && view != null && view.page().equals(pageId)) {
            Object matching = switch (kind) {
                case LABEL -> labels.stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
                case HOTSPOT -> hotspots.stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
                case REGION -> null;
            };
            if (matching != null) pinned = new Pinned(Status.FOUND, matching);
        }
        return pinned;
    }

    public EditorCartographyQueryCodec.CategoryPage categories(String page, int offset) {
        var wanted = new CategoryKey(page, new Categories(offset));
        if (!wanted.equals(categoryQuery)) {
            categoryQuery = wanted;
            categories = null;
            categoriesFailed = false;
            if (reads.pending() != null && reads.pending().query() instanceof Categories) resetRequest();
        }
        return categories;
    }

    public boolean categoriesFailed() { return categoriesFailed; }
    public long categoryGeneration() { return categoryGeneration; }

    public EditorCartographyQueryCodec.LinkGraph graph(String page, CartographyDefinition headers) {
        var wanted = new Graph(headers.pages().stream().limit(net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.MAX_GRAPH_PAGES)
            .map(MapPage::id).toList());
        if (!wanted.equals(graphQuery) || !page.equals(graphPage)) {
            graphPage = page;
            graphQuery = wanted;
            graph = null;
            graphFailed = false;
            if (reads.pending() != null && reads.pending().query() instanceof Graph) resetRequest();
        }
        return graph;
    }

    public EditorCartographyQueryCodec.LinkPage links(String page, String search, int offset, int limit) {
        var wanted = new LinkKey(page, new Links(search, offset, limit));
        if (!wanted.equals(linkQuery)) {
            linkQuery = wanted;
            links = null;
            linksFailed = false;
            if (reads.pending() != null && reads.pending().query() instanceof Links) resetRequest();
        }
        return links;
    }

    public long linkGeneration() { return linkGeneration; }
    public boolean linksFailed() { return graphFailed || linksFailed; }

    public CartographyPages.ConnectionWindow connections(String page, int offset, int limit) {
        var window = new LiveMapPagesProtocol.Connections(Math.min(net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.MAX_LINKS, offset),
            Math.min(LiveMapPagesProtocol.MAX_CONNECTIONS, limit));
        var wanted = new ConnectionKey(page, new Connections(window));
        if (!wanted.equals(connectionQuery)) {
            boolean sameWindow = connectionQuery != null && connections != null && connectionQuery.page().equals(page)
                && connections.offset() == window.offset() && connectionQuery.query().window().limit() == window.limit();
            connectionQuery = wanted;
            if (!sameWindow) connections = null;
            connectionsFailed = false;
            if (reads.pending() != null && reads.pending().query() instanceof Connections) resetRequest();
        }
        return connections;
    }

    public void closeConnections() {
        if (reads.pending() != null && reads.pending().query() instanceof Connections) resetRequest();
        connectionQuery = null;
        connections = null;
        connectionsFailed = false;
    }

    public long regionGeneration() { return regionReads.sequence(); }

    public void selectRegions(String page, int offset) { regionReads.select(page, offset); }

    public MapPage regionPage(MapPage page) { return regionReads.project(page); }

    public boolean regionsReady(String page) { return regionReads.ready(page); }

    public boolean regionsFailed(String page) { return regionReads.failed(page); }

    public EditorCartographyQueryCodec.PositionResult position(String page, Position position, boolean regionInspector) {
        return regionReads.position(page, position, regionInspector);
    }

    public void openPosition(String page, Position position, BooleanSupplier current,
            BiConsumer<EditorCartographyQueryCodec.PositionResult, Throwable> complete) {
        regionReads.open(page, position, current, complete);
        if (reads.pending() != null && reads.pending().query() instanceof Position) resetRequest();
    }

    public void closePosition() {
        regionReads.cancelOpening();
        if (reads.pending() != null && reads.pending().query() instanceof Position) resetRequest();
    }

    public void inbound(String target, BooleanSupplier current,
            BiConsumer<List<EditorCartographyQueryCodec.InboundLink>, Throwable> complete) {
        if (!current.getAsBoolean() || inbound != null) {
            complete.accept(null, new CancellationException());
            return;
        }
        inbound = new InboundRead(target, current, complete, new ArrayList<>());
        resetRequest();
    }

    public void cancelInbound() {
        if (inbound != null) finishInbound(null, new CancellationException());
    }

    private void finishInbound(List<EditorCartographyQueryCodec.InboundLink> rows, Throwable failure) {
        var read = inbound;
        inbound = null;
        resetRequest();
        read.complete().accept(rows, failure);
    }

    public boolean pending() { return reads.pending() != null; }

    public boolean wantsQuery() {
        return inbound != null || regionReads.next() != null || regionReads.nextPresence() != null || pin != null && pinned.status() == Status.LOADING || categoryQuery != null && categories == null && !categoriesFailed
            || graphPage != null && graph == null && !graphFailed || linkQuery != null && links == null && !linksFailed
            || connectionQuery != null && connections == null && !connectionsFailed || offset >= 0 && !windowFailed;
    }

    public void tick(UUID session, long revision) {
        if (inbound != null && !inbound.current().getAsBoolean()) cancelInbound();
        if (!reads.begin(Request.TYPE)) return;
        Query query;
        String page;
        var regions = regionReads.next();
        var presence = regionReads.nextPresence();
        if (inbound != null) {
            query = new Inbound(inbound.rows().size());
            page = inbound.target();
        } else if (pin != null && pinned.status() == Status.LOADING) {
            query = pin.query();
            page = pin.page();
        } else if (regions != null) {
            query = regions.query();
            page = regions.page();
        } else if (categoryQuery != null && categories == null && !categoriesFailed) {
            query = categoryQuery.query();
            page = categoryQuery.page();
        } else if (graphPage != null && graph == null && !graphFailed) {
            query = graphQuery;
            page = graphPage;
        } else if (linkQuery != null && links == null && !linksFailed) {
            query = linkQuery.query();
            page = linkQuery.page();
        } else if (connectionQuery != null && connections == null && !connectionsFailed) {
            query = connectionQuery.query();
            page = connectionQuery.page();
        } else if (offset >= 0 && !windowFailed) {
            var bounds = view.window();
            query = new Viewport(new Overlay(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), bounds.zoom(), offset));
            page = view.page();
        } else if (presence != null) {
            query = presence.query();
            page = presence.page();
        } else return;

        if (reads.exhausted()) {
            switch (query) {
                case Regions ignored -> regionReads.fail(regions);
                case Position ignored -> regionReads.fail(regions == null ? presence : regions);
                case Inbound ignored -> finishInbound(null, new IllegalStateException("Editor inbound links unavailable"));
                case Lookup ignored -> pinned = new Pinned(Status.FAILED, null);
                case Categories ignored -> {
                    categoriesFailed = true;
                    categoryGeneration++;
                }
                case Viewport ignored -> windowFailed = true;
                case Connections ignored -> {
                    connectionsFailed = true;
                    linkGeneration++;
                }
                case Graph ignored -> {
                    graphFailed = true;
                    linkGeneration++;
                }
                case Links ignored -> {
                    linksFailed = true;
                    linkGeneration++;
                }
            }
            resetRequest();
            return;
        }
        reads.send(new Request(session, revision, UUID.randomUUID(), page, query));
    }

    public void receive(Reply reply) {
        var request = reply.request();
        if (!reads.beginDecode(request)) return;
        switch (request.query()) {
            case Regions query -> ClientCartographyNetworking.decodePage(
                () -> EditorCartographyQueryCodec.readRegions(reply.bytes(), query), (result, failure) -> {
                    if (reads.complete(request, failure)) regionReads.receive(request, result);
                });
            case Position ignored -> ClientCartographyNetworking.decodePage(
                () -> EditorCartographyQueryCodec.readPosition(reply.bytes()), (result, failure) -> {
                    if (reads.complete(request, failure)) regionReads.receive(request, result);
                });
            case Connections query -> ClientCartographyNetworking.decodePage(
                () -> LiveMapPagesCodec.readConnections(reply.bytes(), query.window().limit()), (result, failure) -> {
                    if (!reads.complete(request, failure)) return;
                    connections = result;
                    linkGeneration++;
                });
            case Inbound query -> ClientCartographyNetworking.decodePage(
                () -> EditorCartographyQueryCodec.readInbound(reply.bytes(), request.page(), query), (result, failure) -> {
                    if (!reads.complete(request, failure) || inbound == null) return;
                    if (!inbound.current().getAsBoolean()) {
                        cancelInbound();
                        return;
                    }
                    inbound.rows().addAll(result.rows());
                    if (inbound.rows().size() == result.total()) finishInbound(List.copyOf(inbound.rows()), null);
                });
            case Graph query -> ClientCartographyNetworking.decodePage(
                () -> EditorCartographyQueryCodec.readGraph(reply.bytes(), query), (result, failure) -> {
                    if (!reads.complete(request, failure)) return;
                    graph = result;
                    linkGeneration++;
                });
            case Links query -> ClientCartographyNetworking.decodePage(
                () -> EditorCartographyQueryCodec.readLinks(reply.bytes(), query), (result, failure) -> {
                    if (!reads.complete(request, failure)) return;
                    links = result;
                    linkGeneration++;
                });
            case Viewport viewport -> ClientCartographyNetworking.decodePage(
                () -> LiveMapPagesCodec.readOverlays(reply.bytes(), viewport.window().offset()), (result, failure) -> {
                    if (!reads.complete(request, failure)) return;
                    labels.addAll(result.labels());
                    hotspots.addAll(result.hotspots());
                    offset = result.next();
                    projected = projectedInput = null;
                });
            case Categories query -> ClientCartographyNetworking.decodePage(
                () -> EditorCartographyQueryCodec.readCategories(reply.bytes(), query), (result, failure) -> {
                    if (!reads.complete(request, failure)) return;
                    categories = result;
                    categoryGeneration++;
                });
            case Lookup lookup -> ClientCartographyNetworking.decodePage(
                () -> EditorCartographyQueryCodec.readLookup(reply.bytes(), lookup), (result, failure) -> {
                    if (!reads.complete(request, failure)) return;
                    pinned = new Pinned(result.value() == null ? Status.ABSENT : Status.FOUND, result.value());
                });
        }
    }

    public void suspend() { resetRequest(); }

    private void resetRequest() { reads.reset(); }
}
