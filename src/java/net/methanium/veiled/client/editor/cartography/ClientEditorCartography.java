package net.methanium.veiled.client.editor.cartography;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.client.cartography.ClientCartographyNetworking;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.Counts;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderRow;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderWindow;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.InboundLink;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages.Layer;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages.Reply;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages.Request;

public final class ClientEditorCartography {

    private static final class Rows {
        final List<MapElement> labels = new ArrayList<>();
        final List<MapHotspot> links = new ArrayList<>();

        int size(Layer layer) {
            return switch (layer) {
                case LABELS -> labels.size();
                case LINKS -> links.size();
                case ROOT, METADATA, VIEWPORT, RASTER, REGIONS, HEADERS, HEADER -> 0;
            };
        }

        void append(Layer layer, List<?> values) {
            switch (layer) {
                case LABELS -> values.forEach(value -> labels.add((MapElement) value));
                case LINKS -> values.forEach(value -> links.add((MapHotspot) value));
                case ROOT, METADATA, VIEWPORT, RASTER, REGIONS, HEADERS, HEADER -> throw new IllegalArgumentException("Editor cartography metadata has no rows");
            }
        }
    }

    private record ExactRaster(String page, ExactCartographyRaster scratch, BooleanSupplier current,
            BiConsumer<ExactCartographyRaster, Throwable> completed) {}

    private final ClientEditorRaster raster = new ClientEditorRaster();
    private ExactRaster exactRaster;
    private int exactRasterOffset;
    private record ExactGeometry(String page, BooleanSupplier current, Map<String, List<MapHotspot>> inbound,
            Map<String, MapPage> sources, BiConsumer<CartographyDefinition, Throwable> completed) {}
    private ExactGeometry exactGeometry;

    private final Map<String, Rows> pages = new HashMap<>();
    private record HeaderRequest(String search, int offset) {}

    private final Map<String, HeaderRow> headers = new LinkedHashMap<>(16, 0.75f, true);
    private HeaderRequest desiredHeaders;
    private HeaderRequest deliveredHeaders;
    private HeaderRequest unavailableWindow;
    private HeaderWindow headerWindow;
    private HeaderRow selectedHeader;
    private String unavailableHeader;
    private long headerGeneration;

    private EditorCartographyPagesCodec.Root root;
    private final EditorCartographyReadState<Request> reads = new EditorCartographyReadState<>();
    private Layer lastLayer;
    private String page;
    private CartographyDefinition projection;
    private EditorCartographyPagesCodec.Metadata metadata;

    public void clear() {
        cancelGeometry();
        pages.clear();
        headers.clear();
        desiredHeaders = null;
        deliveredHeaders = null;
        unavailableWindow = null;
        headerWindow = null;
        selectedHeader = null;
        unavailableHeader = null;
        headerGeneration++;
        root = null;
        page = null;
        metadata = null;
        raster.clear();
        cancelExactRaster();
        retry();
    }

    public void retry() {
        projection = null;
        unavailableWindow = null;
        resetRequest();
    }

    private void resetRequest() {
        reads.reset();
        lastLayer = null;
    }

    public boolean ready(String selected) { return projection != null && Objects.equals(page, selected); }
    public boolean failed() { return projection == null && requestFailed(); }
    public boolean diagnosticsFailed() {
        return projection != null && metadata == null && lastLayer == Layer.METADATA && requestFailed();
    }
    public EditorCartographyPagesCodec.Metadata metadata() { return metadata; }

    private boolean requestFailed() { return reads.exhausted(); }

    public boolean rasterLoading() { return raster.loading(); }

    public boolean rasterFailed() { return lastLayer == Layer.VIEWPORT && requestFailed(); }

    public boolean permitsOverlayRead() { return reads.pending() == null && exactRaster == null && exactGeometry == null; }

    public PixelTile tile(String id, RasterPageAddress position) { return raster.tile(id, position); }

    public boolean windowed() { return root != null && root.windowed(); }

    public long headerGeneration() { return headerGeneration; }

    public int totalPages() { return root == null ? 0 : root.total(); }

    public int pageOrdinal(String id) {
        if (!windowed()) return root == null ? -1 : root.book().indexedPages().pageOrdinal(id);
        if (root.book().basePageId().equals(id)) return root.baseOrdinal();
        var header = knownHeader(id);
        return header == null ? -1 : header.ordinal();
    }

    public HeaderWindow headers(String search, int offset) {
        if (!windowed()) return null;

        var request = new HeaderRequest(search, offset);
        if (!request.equals(desiredHeaders)) {
            desiredHeaders = request;
            if (lastLayer == Layer.HEADERS) resetRequest();
        }
        if (request.equals(deliveredHeaders)) return headerWindow;

        int total = deliveredHeaders != null && deliveredHeaders.search().equals(search) ? headerWindow.total() : root.total();
        return new HeaderWindow(Math.min(offset, total), total, List.of());
    }

    private HeaderRow knownHeader(String id) {
        if (selectedHeader != null && selectedHeader.page().id().equals(id)) return selectedHeader;
        if (headerWindow != null) {
            for (var row : headerWindow.rows()) {
                if (row.page().id().equals(id)) return row;
            }
        }
        return headers.get(id);
    }

    public void rememberHeader(HeaderRow header) {
        if (!windowed() || header == null || header.ordinal() >= root.total()) return;
        headers.put(header.page().id(), header);
        if (headers.size() > 32) headers.remove(headers.keySet().iterator().next());
    }

    public CartographyDefinition previewBook(CartographyDefinition book, String id) {
        if (!windowed() || book.page(id) != null) return book;
        var header = knownHeader(id);
        if (header == null) return book;

        var pages = new ArrayList<>(book.pages());
        pages.add(header.page());
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages, book.palette());
    }

    private Counts counts(String id) {
        if (root == null) return null;
        var count = root.counts().get(id);
        if (count != null) return count;
        var header = knownHeader(id);
        return header == null ? null : header.counts();
    }

    public int outgoingLinks(String id) {
        var count = counts(id);
        return count == null ? 0 : count.links();
    }

    public int regionCount(String id) {
        var count = counts(id);
        return count == null ? 0 : count.regions();
    }

    public boolean hasDrawing(String id) {
        var count = counts(id);
        return count != null && (count.raster() > 0 || count.labels() > 0);
    }

    public void sample(String pageId, int x, int y, java.util.function.IntConsumer completed) {
        if (projection != null && raster.sample(pageId, x, y, completed) && exactRaster == null) resetRequest();
    }

    public void exactRaster(String pageId, BooleanSupplier current, BiConsumer<ExactCartographyRaster, Throwable> completed) {
        if (!ready(pageId) || exactRaster != null) {
            completed.accept(null, new IllegalStateException("Editor raster is unavailable"));
            return;
        }

        int tiles = counts(pageId).raster();
        if (tiles > CartographyLimits.DOCUMENT_BYTES / 6) {
            completed.accept(null, new IllegalStateException("Editor raster exceeds its read bounds"));
            return;
        }
        exactRaster = new ExactRaster(pageId, new ExactCartographyRaster(tiles), current, completed);
        resetRequest();
    }

    public void pauseRaster() {
        raster.clearDemand();
        cancelExactRaster();
        if (lastLayer == Layer.VIEWPORT) resetRequest();
    }

    private void cancelExactRaster() {
        if (exactRaster != null) finishExactRaster(new CancellationException());
    }

    private void finishExactRaster(Throwable failure) {
        var finished = exactRaster;
        exactRaster = null;
        exactRasterOffset = 0;
        resetRequest();
        if (failure != null) finished.scratch().close();
        try {
            finished.completed().accept(failure == null ? finished.scratch() : null, failure);
        } catch (RuntimeException callbackFailure) {
            finished.scratch().close();
            throw callbackFailure;
        }
    }

    public void exactGeometry(String page, BooleanSupplier current, List<InboundLink> inbound,
            BiConsumer<CartographyDefinition, Throwable> completed) {
        if (!ready(page) || !current.getAsBoolean()) {
            completed.accept(null, new CancellationException());
            return;
        }
        if (exactGeometry != null || exactRaster != null) {
            completed.accept(null, new IllegalStateException("Editor geometry is unavailable"));
            return;
        }
        var grouped = new HashMap<String, List<MapHotspot>>();
        for (var row : inbound) grouped.computeIfAbsent(row.sourcePageId(), ignored -> new ArrayList<>()).add(row.hotspot());
        exactGeometry = new ExactGeometry(page, current, grouped, new LinkedHashMap<>(), completed);
        resetRequest();
    }

    public void cancelGeometry() {
        if (exactGeometry != null) finishGeometry(null, new CancellationException());
    }

    private void finishGeometry(CartographyDefinition geometry, Throwable failure) {
        var completed = exactGeometry;
        exactGeometry = null;
        var pageRows = pages.get(completed.page());
        pageRows.labels.clear();
        pageRows.links.clear();
        resetRequest();
        completed.completed().accept(geometry, failure);
    }

    private boolean loadGeometry(UUID session, long revision) {
        var exact = exactGeometry;
        if (!exact.current().getAsBoolean()) {
            cancelGeometry();
            return false;
        }
        if (requestRows(session, revision, exact.page(), Layer.LABELS)
                || requestRows(session, revision, exact.page(), Layer.LINKS)) {
            if (!requestFailed()) return true;
            finishGeometry(null, new IllegalStateException("Editor geometry read failed"));
            return false;
        }

        if (windowed()) {
            for (var source : exact.inbound().keySet()) {
                if (exact.sources().containsKey(source)) continue;
                var header = projection.page(source);
                if (header != null) {
                    exact.sources().put(source, header);
                    continue;
                }
                var known = knownHeader(source);
                if (known != null) {
                    exact.sources().put(source, known.page());
                    continue;
                }

                if (!source.equals(unavailableHeader) && !requestFailed()) {
                    request(session, revision, Layer.HEADER, source, 0);
                    return true;
                }
                finishGeometry(null, new IllegalStateException("Editor geometry source page is unavailable"));
                return false;
            }
        }

        var geometry = new ArrayList<MapPage>();
        var basis = new LinkedHashMap<String, MapPage>();
        projection.pages().forEach(header -> basis.put(header.id(), header));
        basis.putAll(exact.sources());
        for (var header : basis.values()) {
            if (header.id().equals(exact.page())) {
                var rows = pages.get(header.id());
                geometry.add(new MapPage(header.id(), header.displayName(), header.width(), header.height(), header.projection(),
                    new MapDrawing(rows.labels), rows.links, header.worldRegions()));
            } else geometry.add(CartographyEdits.hotspots(header, exact.inbound().getOrDefault(header.id(), List.of())));
        }
        finishGeometry(new CartographyDefinition(projection.basePageId(), projection.automaticPageSelection(),
            projection.fallback(), geometry, projection.palette()), null);
        return false;
    }

    public void tick(UUID session, long revision, String selected, ClientEditorRaster.Demand demand,
            Consumer<CartographyDefinition> loaded) {
        if (root == null) {
            request(session, revision, Layer.ROOT, "", 0);
            return;
        }

        String base = root.book().basePageId();
        String nextPage = selected == null || selected.isEmpty() || selected.equals(unavailableHeader) ? base : selected;
        if (!windowed() && root.book().page(nextPage) == null) nextPage = base;
        if (windowed() && !nextPage.equals(base) && knownHeader(nextPage) == null) {
            if (lastLayer != Layer.HEADER) {
                projection = null;
                resetRequest();
            }
            request(session, revision, Layer.HEADER, nextPage, 0);
            return;
        }

        if (!Objects.equals(page, nextPage)) {
            cancelGeometry();
            cancelExactRaster();
            retry();
            selectedHeader = knownHeader(nextPage);
            pages.computeIfAbsent(nextPage, ignored -> new Rows());
            page = nextPage;
        }

        if (projection == null) {
            projection = projection();
            loaded.accept(projection);
            return;
        }

        if (exactGeometry != null && loadGeometry(session, revision)) return;

        if (exactRaster != null) {
            var exact = exactRaster;
            if (!exact.current().getAsBoolean() || !page.equals(exact.page())) {
                cancelExactRaster();
            } else if (recordExactRaster(session, revision, exact)) {
                return;
            }
        }

        if (windowed() && desiredHeaders != null && !desiredHeaders.equals(deliveredHeaders)
                && !desiredHeaders.equals(unavailableWindow) && (reads.pending() == null || lastLayer == Layer.HEADERS)) {
            if (lastLayer != Layer.HEADERS) resetRequest();
            request(session, revision, Layer.HEADERS, desiredHeaders.search(), desiredHeaders.offset());
            if (!requestFailed()) return;
            unavailableWindow = desiredHeaders;
            resetRequest();
        }

        var pending = reads.pending();
        if (raster.update(demand) && lastLayer == Layer.VIEWPORT
                && (pending == null || !raster.isSample(pending.page(), pending.viewport().positions()))) resetRequest();

        var diagnostics = windowed() ? deliveredHeaders : new HeaderRequest("", 0);
        if (metadata == null && diagnostics != null && !requestFailed() && lastLayer != Layer.VIEWPORT) {
            request(session, revision, Layer.METADATA, diagnostics.search(), diagnostics.offset());
            return;
        }
        var query = raster.query();
        if (query != null) {
            request(session, revision, Layer.VIEWPORT, query.page(), 0, new LiveMapPagesProtocol.Raster(query.positions()));
            if (requestFailed()) raster.cancelSample();
        }
    }

    private CartographyDefinition projection() {
        var book = root.book();
        if (!windowed()) return book;

        var selected = new LinkedHashMap<String, MapPage>();
        selected.put(book.basePageId(), book.page(book.basePageId()));
        if (headerWindow != null) {
            for (var header : headerWindow.rows()) selected.put(header.page().id(), header.page());
        }
        if (selectedHeader != null) selected.put(selectedHeader.page().id(), selectedHeader.page());
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(),
            List.copyOf(selected.values()), book.palette());
    }

    private boolean recordExactRaster(UUID session, long revision, ExactRaster exact) {
        if (exactRasterOffset == counts(exact.page()).raster()) {
            finishExactRaster(null);
        } else {
            request(session, revision, Layer.RASTER, exact.page(), exactRasterOffset);
            if (!requestFailed()) return true;
            finishExactRaster(new IllegalStateException("Editor raster read failed"));
        }
        return false;
    }

    private boolean requestRows(UUID session, long revision, String id, Layer layer) {
        int offset = pages.get(id).size(layer);
        if (offset == counts(id).size(layer)) return false;
        request(session, revision, layer, id, offset);
        return true;
    }

    private void request(UUID session, long revision, Layer layer, String id, int offset) {
        request(session, revision, layer, id, offset, null);
    }

    private void request(UUID session, long revision, Layer layer, String id, int offset, LiveMapPagesProtocol.Raster viewport) {
        if (!reads.begin(Request.TYPE) || reads.exhausted()) return;
        lastLayer = layer;
        reads.send(new Request(session, revision, UUID.randomUUID(), layer, id, offset, viewport));
    }

    public void receive(Reply reply) {
        var request = reply.request();
        if (!reads.beginDecode(request)) return;
        if (request.layer() == Layer.ROOT) {
            ClientCartographyNetworking.decodePage(() -> EditorCartographyPagesCodec.root(reply.bytes()), (value, failure) -> {
                if (!complete(request, failure)) return;
                root = value;
                for (var id : value.counts().keySet()) pages.put(id, new Rows());
            });
        } else if (request.layer() == Layer.HEADERS) {
            ClientCartographyNetworking.decodePage(() -> EditorCartographyPagesCodec.readHeaders(reply.bytes()), (value, failure) -> {
                if (!complete(request, failure)) return;
                deliveredHeaders = new HeaderRequest(request.page(), request.offset());
                headerWindow = value;
                metadata = null;
                projection = null;
                headerGeneration++;
            });
        } else if (request.layer() == Layer.HEADER) {
            ClientCartographyNetworking.decodePage(() -> EditorCartographyPagesCodec.readHeader(reply.bytes()), (value, failure) -> {
                if (!complete(request, failure)) return;
                if (value == null) unavailableHeader = request.page();
                else {
                    if (!value.page().id().equals(request.page()) || value.ordinal() >= root.total()) return;
                    rememberHeader(value);
                }
            });
        } else if (request.layer() == Layer.METADATA) {
            ClientCartographyNetworking.decodePage(() -> EditorCartographyPagesCodec.readMetadata(reply.bytes()), (value, failure) -> {
                if (complete(request, failure)) metadata = value;
            });
        } else if (request.layer() == Layer.VIEWPORT) {
            ClientCartographyNetworking.decodePage(() -> LiveMapPagesCodec.readRaster(reply.bytes(), request.viewport()), (value, failure) -> {
                if (complete(request, failure)) raster.receive(request.page(), request.viewport().positions(), value);
            });
        } else if (request.layer() == Layer.RASTER) {
            receiveExactRaster(request, reply);
        } else {
            int total = counts(request.page()).size(request.layer());
            ClientCartographyNetworking.decodePage(() -> EditorCartographyPagesCodec.rows(reply.bytes(), request, total), (value, failure) -> {
                if (complete(request, failure)) pages.get(request.page()).append(request.layer(), value);
            });
        }
    }

    private void receiveExactRaster(Request request, Reply reply) {
        var exact = Objects.requireNonNull(exactRaster);
        int total = counts(request.page()).raster();
        ClientCartographyNetworking.decodePage(() -> exact.scratch().append(request.offset(),
            EditorCartographyPagesCodec.rows(reply.bytes(), request, total), reply.byteCount()), (offset, failure) -> {
                if (exactRaster != exact || !request.equals(reads.pending())) return;
                if (failure instanceof IOException) finishExactRaster(failure);
                else if (complete(request, failure)) exactRasterOffset = offset;
            });
    }

    private boolean complete(Request request, Throwable failure) {
        if (!reads.complete(request, failure)) return false;
        lastLayer = null;
        return true;
    }
}
