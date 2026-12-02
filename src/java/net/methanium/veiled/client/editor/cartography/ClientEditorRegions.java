package net.methanium.veiled.client.editor.cartography;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.PositionResult;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.RegionPage;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Position;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Query;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Regions;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Request;

final class ClientEditorRegions {
    record Read(String page, Query query) {}
    private record LocationRead(Read read, BooleanSupplier current, BiConsumer<PositionResult, Throwable> complete) {}

    private static final class PositionRead {
        private Read wanted;
        private PositionResult result;
        private PositionResult previous;
        private boolean failed;

        PositionResult demand(Read next, boolean holdSample) {
            if (holdSample && wanted != null && wanted.page().equals(next.page())) {
                if (next() != null) return previous;
                previous = result;
            } else previous = null;
            if (!next.equals(wanted)) {
                wanted = next;
                result = null;
                failed = false;
            }
            return result == null ? previous : result;
        }

        Read next() { return result == null && !failed ? wanted : null; }

        boolean complete(Read read, PositionResult value) {
            if (!read.equals(wanted)) return false;
            result = value;
            failed = value == null;
            return true;
        }
    }

    private final List<MapWorldRegion> regions = new ArrayList<>();
    private String page;
    private int first;
    private boolean complete;
    private boolean regionsFailed;
    private MapPage projectedInput;
    private MapPage projected;
    private PositionRead presence = new PositionRead();
    private PositionRead inspector = new PositionRead();
    private LocationRead opening;
    private long sequence;

    long sequence() { return sequence; }

    void clear() {
        cancelOpening();
        regions.clear();
        page = null;
        first = 0;
        complete = false;
        regionsFailed = false;
        projected = projectedInput = null;
        presence = new PositionRead();
        inspector = new PositionRead();
        sequence++;
    }

    void select(String pageId, int offset) {
        if (Objects.equals(page, pageId) && first == offset) return;
        page = pageId;
        first = offset;
        regions.clear();
        projected = projectedInput = null;
        complete = false;
        regionsFailed = false;
    }

    boolean ready(String pageId) { return complete && Objects.equals(page, pageId); }
    boolean failed(String pageId) { return regionsFailed && Objects.equals(page, pageId); }

    MapPage project(MapPage page) {
        if (!ready(page.id())) return page;
        if (projectedInput != page) {
            projectedInput = page;
            projected = CartographyEdits.regions(page, regions);
        }
        return projected;
    }

    PositionResult position(String page, Position query, boolean regionInspector) {
        var slot = regionInspector ? inspector : presence;
        return slot.demand(new Read(page, query), !regionInspector);
    }

    void open(String page, Position query, BooleanSupplier current, BiConsumer<PositionResult, Throwable> complete) {
        cancelOpening();
        opening = new LocationRead(new Read(page, query), current, complete);
    }

    void cancelOpening() {
        if (opening != null) finishOpening(null, new CancellationException());
    }

    private void finishOpening(PositionResult result, Throwable failure) {
        var read = opening;
        opening = null;
        read.complete().accept(result, failure);
    }

    Read next() {
        if (opening != null) {
            if (opening.current().getAsBoolean()) return opening.read();
            cancelOpening();
        }
        if (page != null && !complete && !regionsFailed) return new Read(page, new Regions(first + regions.size()));
        return inspector.next();
    }

    Read nextPresence() { return presence.next(); }

    void receive(Request request, RegionPage result) {
        if (!Objects.equals(page, request.page()) || result.offset() != first + regions.size()) return;
        regions.addAll(result.rows());
        if (result.total() > net.methanium.veiled.map.cartography.validation.CartographyLimits.WORLD_REGIONS
                || first + regions.size() == result.total()) {
            complete = true;
            sequence++;
        }
    }

    void receive(Request request, PositionResult result) {
        var read = new Read(request.page(), request.query());
        if (opening != null && opening.read().equals(read)) {
            if (opening.current().getAsBoolean()) finishOpening(result, null);
            else cancelOpening();
        }
        completePosition(read, result);
    }

    void fail(Read read) {
        if (opening != null && opening.read().equals(read)) {
            finishOpening(null, new IllegalStateException("Editor position resolution failed"));
        } else if (read.query() instanceof Regions && Objects.equals(page, read.page())) {
            regionsFailed = true;
            sequence++;
        } else completePosition(read, null);
    }
    private void completePosition(Read read, PositionResult result) {
        presence.complete(read, result);
        if (inspector.complete(read, result)) sequence++;
    }

}
