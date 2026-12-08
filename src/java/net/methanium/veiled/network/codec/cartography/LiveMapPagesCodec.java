package net.methanium.veiled.network.codec.cartography;

import static net.methanium.veiled.network.codec.cartography.CartographyPayloadBuffer.encode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.CartographyRows.Bounds;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPlayerMarker;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.Counts;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderRow;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderWindow;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.minecraft.network.FriendlyByteBuf;

public final class LiveMapPagesCodec {
    public record RootDocument(CartographyDefinition book, Map<String, Integer> outgoing, HeaderWindow initial) {}
    public record Overlays(int next, List<MapElement> labels, List<MapHotspot> hotspots) {}
    public record HotspotHit(int next, MapHotspot hotspot) {}
    public record Location(String selectedPage, MapPlayerMarker.Presence currentPagePresence) {
        public Location {
            if (!CartographyValidator.validId(selectedPage)) throw new IllegalArgumentException("Invalid live map location");
        }
    }

    private LiveMapPagesCodec() {}

    public static byte[] root(CartographyDefinition book) {
        return encode(LiveMapPagesProtocol.MAX_ROOT_BYTES, out -> {
            var base = book.page(book.basePageId());
            if (base == null) throw new IllegalArgumentException("Missing live map base page");
            CartographyWireHeader.write(out, book.basePageId(), book.automaticPageSelection(), book.fallback(), book.palette());
            out.writeVarInt(0);
            EditorCartographyPagesCodec.writeHeader(out, EditorCartographyPagesCodec.headerRow(book, base));
            EditorCartographyPagesCodec.writeHeaders(out, EditorCartographyPagesCodec.headerWindow(book, "", 0));
        });
    }

    public static RootDocument readRoot(byte[] bytes) {
        return decode(bytes, in -> {
            var root = CartographyWireHeader.read(in);
            int count = MapElementCodec.count(in, 64);
            if (count == 0) {
                var base = EditorCartographyPagesCodec.readHeader(in);
                var initial = EditorCartographyPagesCodec.readHeaders(in);
                if (base == null || !base.page().id().equals(root.basePageId()) || base.ordinal() >= initial.total()
                        || initial.first() != 0 || initial.rows().size() != Math.min(EditorCartographyPagesCodec.HEADER_WINDOW, initial.total()))
                    throw new IllegalArgumentException("Invalid live map base page or initial window");
                for (int ordinal = 0; ordinal < initial.rows().size(); ordinal++) {
                    var row = initial.rows().get(ordinal);
                    if (row.ordinal() != ordinal || (ordinal == base.ordinal()) != row.page().id().equals(base.page().id())
                            || ordinal == base.ordinal() && !row.equals(base))
                        throw new IllegalArgumentException("Invalid initial live map page order");
                }
                return rootDocument(root, base, initial);
            }
            var rows = new ArrayList<HeaderRow>(count);
            for (int i = 0; i < count; i++) {
                var page = MapPageHeader.read(in, CartographyLimits.HISTORICAL_PAGE_DIMENSION);
                int links = MapElementCodec.count(in, CartographyLimits.HOTSPOTS);
                if (!CartographyValidator.validId(page.id()) || page.width() < 1 || page.height() < 1
                        || !CartographyValidator.validProjection(page.projection())) throw new IllegalArgumentException("Invalid live map page header");
                var header = new MapPage(page.id(), page.name(), page.width(), page.height(), page.projection(),
                    MapDrawing.empty(), List.of(), List.of());
                rows.add(new HeaderRow(i, header, new Counts(0, 0, links, 0)));
            }
            var base = rows.stream().filter(row -> row.page().id().equals(root.basePageId())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Missing live map base page"));
            return rootDocument(root, base, new HeaderWindow(0, count, rows));
        });
    }

    private static RootDocument rootDocument(CartographyWireHeader root, HeaderRow base, HeaderWindow initial) {
        var pages = new ArrayList<MapPage>();
        var outgoing = new HashMap<String, Integer>();
        for (var row : initial.rows()) {
            var page = row.page();
            if (outgoing.putIfAbsent(page.id(), row.counts().links()) != null)
                throw new IllegalArgumentException("Duplicate live map page ID");
            pages.add(page);
        }
        if (outgoing.putIfAbsent(base.page().id(), base.counts().links()) == null) pages.add(base.page());
        var book = new CartographyDefinition(root.basePageId(), root.automaticPageSelection(), root.fallback(), pages, root.palette());
        return new RootDocument(book, Map.copyOf(outgoing), initial);
    }

    public static byte[] headers(CartographyDefinition book, LiveMapPagesProtocol.Headers query) {
        var window = EditorCartographyPagesCodec.headerWindow(book, query.search(), query.offset());
        return page(out -> EditorCartographyPagesCodec.writeHeaders(out, window));
    }

    public static byte[] header(CartographyDefinition book, LiveMapPagesProtocol.Header query) {
        var page = book.page(query.id());
        var row = page == null ? null : EditorCartographyPagesCodec.headerRow(book, page);
        return page(out -> EditorCartographyPagesCodec.writeHeader(out, row));
    }

    public static byte[] raster(MapPage page, LiveMapPagesProtocol.Raster query) {
        return page(out -> {
            for (var position : query.positions()) {
                var value = position.x() * position.side() >= page.width() || position.y() * position.side() >= page.height()
                    ? null : position.read(page.drawing().pixels());
                out.writeBoolean(value != null);
                if (value != null) PixelCodec.writeTile(out, value);
            }
        });
    }

    public static List<PixelTile> readRaster(byte[] bytes, LiveMapPagesProtocol.Raster query) {
        return decode(bytes, in -> {
            var tiles = new ArrayList<PixelTile>(query.positions().size());
            for (var position : query.positions()) {
                var tile = in.readBoolean() ? PixelCodec.readTile(in) : null;
                if (tile != null && (tile.tileX() != position.x() || tile.tileY() != position.y())) {
                    throw new IllegalArgumentException("Unexpected live raster address");
                }
                tiles.add(tile);
            }
            return tiles;
        });
    }

    public static byte[] overlays(MapPage page, LiveMapPagesProtocol.Overlay window) {
        var labels = CartographyRows.freeze(page.drawing().elements());
        var hotspots = CartographyRows.freeze(page.hotspots());
        var resultLabels = new ArrayList<MapElement>();
        var resultHotspots = new ArrayList<MapHotspot>();
        int labelCount = labels.size();
        int end = Math.addExact(labelCount, hotspots.size());
        int offset = window.offset();
        int remaining = 128;
        double padding = 32 / window.zoom();
        // Label width depends on the viewer's font, so anchors to the left remain candidates.
        double minimumAnchor = Math.nextDown(Math.nextDown((double) window.top()) - padding);
        var anchors = new Bounds(Double.NEGATIVE_INFINITY, minimumAnchor, window.right(), window.bottom());
        while (offset < labelCount && remaining > 0 && resultLabels.size() < LiveMapPagesProtocol.MAX_OVERLAYS) {
            offset = labels.nextWithin(offset, anchors);
            if (offset == labelCount) break;
            var label = (MapElement.Label) labels.get(offset++);
            var point = label.position();
            var style = label.style();
            remaining--;
            if (point.x() <= window.right() && point.y() <= window.bottom() && point.y() + padding >= window.top()
                    && style.minimumZoom() <= window.zoom() && window.zoom() <= style.maximumZoom()) resultLabels.add(label);
        }

        var bounds = new Bounds(window.left(), window.top(), window.right(), window.bottom());
        while (offset >= labelCount && offset < end && remaining > 0
                && resultLabels.size() + resultHotspots.size() < LiveMapPagesProtocol.MAX_OVERLAYS) {
            offset = labelCount + hotspots.nextWithin(offset - labelCount, bounds);
            if (offset == end) break;
            var hotspot = hotspots.get(offset++ - labelCount);
            remaining--;
            if (intersects(hotspot, window)) resultHotspots.add(hotspot);
        }

        int next = offset < end ? offset : -1;
        return page(out -> {
            out.writeVarInt(next);
            out.writeVarInt(resultLabels.size());
            resultLabels.forEach(label -> MapElementCodec.write(out, label));
            out.writeVarInt(resultHotspots.size());
            resultHotspots.forEach(hotspot -> MapHotspotCodec.write(out, hotspot));
        });
    }

    private static boolean intersects(MapHotspot hotspot, LiveMapPagesProtocol.Overlay window) {
        double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        for (var point : hotspot.polygon()) {
            left = Math.min(left, point.x());
            top = Math.min(top, point.y());
            right = Math.max(right, point.x());
            bottom = Math.max(bottom, point.y());
        }
        return left <= window.right() && top <= window.bottom() && right >= window.left() && bottom >= window.top();
    }

    public static Overlays readOverlays(byte[] bytes, int offset) {
        return decode(bytes, in -> {
            int next = in.readVarInt();
            if (next != -1 && next <= offset) {
                throw new IllegalArgumentException("Invalid live overlay continuation");
            }
            int count = MapElementCodec.count(in, LiveMapPagesProtocol.MAX_OVERLAYS);
            var labels = new ArrayList<MapElement>(count);
            for (int i = 0; i < count; i++) labels.add(MapElementCodec.read(in));
            int links = MapElementCodec.count(in, LiveMapPagesProtocol.MAX_OVERLAYS - count);
            var hotspots = new ArrayList<MapHotspot>(links);
            for (int i = 0; i < links; i++) hotspots.add(MapHotspotCodec.read(in));
            return new Overlays(next, List.copyOf(labels), List.copyOf(hotspots));
        });
    }

    public static byte[] hotspotHit(MapPage page, LiveMapPagesProtocol.HotspotHit query) {
        var rows = CartographyRows.freeze(page.hotspots());
        var point = query.point();
        int next = rows.size();
        var candidates = new ArrayList<MapHotspot>();
        if (query.offset() < rows.size() && CartographyValidator.inside(page, point)) {
            var bounds = new Bounds(point.x(), point.y(), point.x(), point.y());
            next = query.offset();
            int limit = next + Math.min(rows.size() - next, 4096);
            for (int attempts = 0; next < limit && attempts < 128; attempts++) {
                next = rows.nextWithin(next, limit, bounds);
                if (next == limit) break;
                candidates.add(rows.get(next++));
            }
        }
        var hit = MapPolygons.hit(candidates, point);
        int continuation = next < rows.size() ? next : -1;
        return page(out -> {
            out.writeVarInt(continuation).writeBoolean(hit != null);
            if (hit != null) MapHotspotCodec.write(out, hit);
        });
    }

    public static HotspotHit readHotspotHit(byte[] bytes, LiveMapPagesProtocol.HotspotHit query) {
        return decode(bytes, in -> {
            int next = in.readVarInt();
            if (next != -1 && next <= query.offset()) throw new IllegalArgumentException("Invalid live hotspot continuation");
            var hotspot = in.readBoolean() ? MapHotspotCodec.read(in) : null;
            if (hotspot != null && !MapPolygons.contains(hotspot.polygon(), query.point()))
                throw new IllegalArgumentException("Live hotspot misses the requested point");
            return new HotspotHit(next, hotspot);
        });
    }

    public static byte[] connections(CartographyPages.ConnectionWindow window) {
        return page(out -> {
            out.writeVarInt(window.offset());
            out.writeVarInt(window.total());
            out.writeVarInt(window.rows().size());
            for (var row : window.rows()) {
                out.writeUtf(row.pageId(), CartographyLimits.ID_LENGTH);
                out.writeDouble(row.focus().x()).writeDouble(row.focus().y()).writeBoolean(row.outgoing());
                out.writeUtf(row.label(), CartographyLimits.NAME_LENGTH);
            }
        });
    }

    public static CartographyPages.ConnectionWindow readConnections(byte[] bytes, int limit) {
        return decode(bytes, in -> {
            int offset = MapElementCodec.count(in, Integer.MAX_VALUE);
            int total = MapElementCodec.count(in, Integer.MAX_VALUE);
            int count = MapElementCodec.count(in, limit);
            if (offset > total || count > total - offset) throw new IllegalArgumentException("Invalid live connection cursor");
            var rows = new ArrayList<CartographyPages.Connection>(count);
            for (int i = 0; i < count; i++) {
                String id = in.readUtf(CartographyLimits.ID_LENGTH);
                var focus = new MapPoint(in.readDouble(), in.readDouble());
                if (!CartographyValidator.validId(id) || !CartographyValidator.validPoint(focus))
                    throw new IllegalArgumentException("Invalid live map connection");
                rows.add(new CartographyPages.Connection(id, focus, in.readBoolean(), in.readUtf(CartographyLimits.NAME_LENGTH)));
            }
            return new CartographyPages.ConnectionWindow(offset, total, rows);
        });
    }

    public static byte[] location(Location location) {
        return page(out -> {
            out.writeUtf(location.selectedPage, CartographyLimits.ID_LENGTH);
            out.writeEnum(location.currentPagePresence);
        });
    }

    public static Location readLocation(byte[] bytes) {
        return decode(bytes, in -> new Location(in.readUtf(CartographyLimits.ID_LENGTH), in.readEnum(MapPlayerMarker.Presence.class)));
    }

    public static byte[] writeDiagnostics(Set<String> invalid, int limit) {
        if (invalid.size() > limit || invalid.stream().anyMatch(id -> !CartographyValidator.validId(id)))
            throw new IllegalArgumentException("Invalid diagnostics page IDs");
        return page(out -> {
            out.writeVarInt(invalid.size());
            invalid.stream().sorted().forEach(id -> out.writeUtf(id, CartographyLimits.ID_LENGTH));
        });
    }

    public static Set<String> readDiagnostics(byte[] bytes, int limit) {
        return decode(bytes, in -> {
            int count = MapElementCodec.count(in, limit);
            var invalid = new HashSet<String>();
            for (int i = 0; i < count; i++) {
                String id = in.readUtf(CartographyLimits.ID_LENGTH);
                if (!CartographyValidator.validId(id) || !invalid.add(id))
                    throw new IllegalArgumentException("Invalid diagnostics reply page ID");
            }
            return Set.copyOf(invalid);
        });
    }

    public static Set<String> readDiagnostics(byte[] bytes, LiveMapPagesProtocol.Diagnostics query) {
        var invalid = readDiagnostics(bytes, query.pageIds().size());
        if (!query.pageIds().containsAll(invalid)) throw new IllegalArgumentException("Diagnostics reply exceeds request scope");
        return invalid;
    }

    private static byte[] page(Consumer<FriendlyByteBuf> write) {
        return encode(LiveMapPagesProtocol.MAX_PAGE_BYTES, write);
    }

    private static <T> T decode(byte[] bytes, Function<FriendlyByteBuf, T> read) {
        return CartographyPayloadBuffer.decode(bytes, "Trailing live map payload", read);
    }
}
