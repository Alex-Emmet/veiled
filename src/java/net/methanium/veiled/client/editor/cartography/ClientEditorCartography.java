package net.methanium.veiled.client.editor.cartography;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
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
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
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
                case ROOT, METADATA, VIEWPORT, RASTER, REGIONS -> 0;
            };
        }

        void append(Layer layer, List<?> values) {
            switch (layer) {
                case LABELS -> values.forEach(value -> labels.add((MapElement) value));
                case LINKS -> values.forEach(value -> links.add((MapHotspot) value));
                case ROOT, METADATA, VIEWPORT, RASTER, REGIONS -> throw new IllegalArgumentException("Editor cartography metadata has no rows");
            }
        }
    }

    private record ExactRaster(String page, ExactCartographyRaster scratch, BooleanSupplier current,
            BiConsumer<ExactCartographyRaster, Throwable> completed) {}

    private final ClientEditorRaster raster = new ClientEditorRaster();
    private ExactRaster exactRaster;
    private int exactRasterOffset;
    private record ExactGeometry(String page, BooleanSupplier current, Map<String, List<MapHotspot>> inbound,
            BiConsumer<CartographyDefinition, Throwable> completed) {}
    private ExactGeometry exactGeometry;

    private final Map<String, Rows> pages = new HashMap<>();
    private EditorCartographyPagesCodec.Root root;
    private final EditorCartographyReadState<Request> reads = new EditorCartographyReadState<>();
    private Layer lastLayer;
    private String page;
    private CartographyDefinition projection;
    private EditorCartographyPagesCodec.Metadata metadata;

    public void clear() {
        cancelGeometry();
        pages.clear();
        root = null;
        page = null;
        metadata = null;
        raster.clear();
        cancelExactRaster();
        retry();
    }

    public void retry() {
        projection = null;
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

    public int outgoingLinks(String id) {
        var counts = root == null ? null : root.counts().get(id);
        return counts == null ? 0 : counts.links();
    }

    public boolean hasDrawing(String id) {
        var count = root == null ? null : root.counts().get(id);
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

        exactRaster = new ExactRaster(pageId, new ExactCartographyRaster(root.counts().get(pageId).raster()), current, completed);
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
        exactGeometry = new ExactGeometry(page, current, grouped, completed);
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

        var geometry = new ArrayList<MapPage>(projection.pages().size());
        for (var header : projection.pages()) {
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

        String nextPage = root.book().page(selected) == null ? root.book().basePageId() : selected;
        if (!Objects.equals(page, nextPage)) {
            cancelGeometry();
            cancelExactRaster();
            retry();
            page = nextPage;
        }

        if (projection == null) {
            projection = root.book();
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

        var pending = reads.pending();
        if (raster.update(demand) && lastLayer == Layer.VIEWPORT
                && (pending == null || !raster.isSample(pending.page(), pending.viewport().positions()))) resetRequest();

        if (metadata == null && !requestFailed() && lastLayer != Layer.VIEWPORT) {
            request(session, revision, Layer.METADATA, "", 0);
            return;
        }
        var query = raster.query();
        if (query != null) {
            request(session, revision, Layer.VIEWPORT, query.page(), 0, new LiveMapPagesProtocol.Raster(query.positions()));
            if (requestFailed()) raster.cancelSample();
        }
    }

    private boolean recordExactRaster(UUID session, long revision, ExactRaster exact) {
        if (exactRasterOffset == root.counts().get(exact.page()).raster()) {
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
        if (offset == root.counts().get(id).size(layer)) return false;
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
            int total = root.counts().get(request.page()).size(request.layer());
            ClientCartographyNetworking.decodePage(() -> EditorCartographyPagesCodec.rows(reply.bytes(), request, total), (value, failure) -> {
                if (complete(request, failure)) pages.get(request.page()).append(request.layer(), value);
            });
        }
    }

    private void receiveExactRaster(Request request, Reply reply) {
        var exact = Objects.requireNonNull(exactRaster);
        int total = root.counts().get(request.page()).raster();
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
