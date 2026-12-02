package net.methanium.veiled.network.codec.cartography;

import static net.methanium.veiled.network.codec.cartography.CartographyPayloadBuffer.encodeEditor;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPageResolver;
import net.methanium.veiled.map.cartography.model.MapPlayerMarker;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction.OpenPage;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Categories;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Connections;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Graph;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Inbound;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Links;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Lookup;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Query;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Position;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Regions;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Viewport;
import net.minecraft.network.FriendlyByteBuf;

public final class EditorCartographyQueryCodec {
    public record ObjectResult(Object value) {}
    public record CategoryPage(int offset, int total, List<String> values) {}
    public record LinkGraph(List<LinkPair> pairs, Set<String> reachable) {}
    public record LinkPair(String sourcePageId, String targetPageId, int count) {}
    public record LinkPage(int offset, int total, List<LinkRow> rows) {}
    public record LinkRow(String sourcePageId, String targetPageId, String sourceName, String targetName, String hotspotId,
            String label, MapPoint focus, int priority, boolean reciprocal) {}
    public record InboundLink(String sourcePageId, MapHotspot hotspot) {}
    public record InboundPage(int offset, int total, List<InboundLink> rows) {}
    public record RegionPage(int offset, int total, List<MapWorldRegion> rows) {}
    public record PositionResult(String resolvedPage, MapPlayerMarker.Presence presence, String previewPage,
            EditorCartographyPagesCodec.HeaderRow resolvedHeader, EditorCartographyPagesCodec.HeaderRow previewHeader) {}

    public static final class DocumentReads {
        private WeakReference<CartographyDefinition> document = new WeakReference<>(null);
        private List<String> categories = List.of();
        private final EditorCartographyLinks links = new EditorCartographyLinks();

        private CategoryPage categories(CartographyDefinition book, Categories query) {
            if (document.get() != book) {
                var sorted = new TreeSet<String>();
                for (var page : book.pages()) for (var element : page.drawing().elements()) {
                    if (element instanceof MapElement.Label label && !label.style().category().isBlank())
                        sorted.add(label.style().category());
                }
                categories = List.copyOf(sorted);
                document = new WeakReference<>(book);
            }
            int start = Math.min(query.offset(), categories.size());
            int end = start + Math.min(categories.size() - start, EditorCartographyQueries.CATEGORY_ROWS);
            return new CategoryPage(start, categories.size(), categories.subList(start, end));
        }
    }

    private EditorCartographyQueryCodec() {}

    public static byte[] write(DocumentReads reads, CartographyDefinition book, String page, Query query) {
        return switch (query) {
            case Viewport viewport -> LiveMapPagesCodec.overlays(book.page(page), viewport.window());
            case Lookup lookup -> writeLookup(book.page(page), lookup);
            case Categories categories -> writeCategories(reads.categories(book, categories));
            case Graph graph -> writeGraph(reads.links.graph(book), graph.pages());
            case Links links -> writeLinks(reads.links.links(book, links));
            case Inbound inbound -> writeInbound(reads.links.inbound(book, page, inbound));
            case Connections connections -> LiveMapPagesCodec.connections(
                book.indexedPages().connections(page, connections.window().offset(), connections.window().limit()));
            case Regions regions -> writeRegions(book.page(page), regions);
            case Position position -> writePosition(book, page, position);
        };
    }

    private record RowWindow(int offset, int total, int count) {
        static RowWindow read(FriendlyByteBuf in, int maxRows, int limit) {
            return new RowWindow(MapElementCodec.count(in, maxRows), MapElementCodec.count(in, maxRows),
                MapElementCodec.count(in, limit));
        }

        boolean matches(int requested, int limit, boolean fill) {
            int maximum = fill ? Math.max(0, total - limit) : total;
            return offset == Math.min(requested, maximum) && count == Math.min(limit, total - offset);
        }
    }

    private static void writeWindow(FriendlyByteBuf out, int offset, int total, int count) {
        out.writeVarInt(offset);
        out.writeVarInt(total);
        out.writeVarInt(count);
    }

    private static byte[] writeCategories(CategoryPage page) {
        return encodeEditor(out -> {
            writeWindow(out, page.offset(), page.total(), page.values().size());
            for (var value : page.values()) out.writeUtf(value, CartographyLimits.NAME_LENGTH);
        });
    }

    public static CategoryPage readCategories(byte[] bytes, Categories request) {
        return decode(bytes, in -> {
            int limit = EditorCartographyQueries.CATEGORY_ROWS;
            var window = RowWindow.read(in, EditorCartographyQueries.MAX_CATEGORIES, limit);
            if (!window.matches(request.offset(), limit, false)) throw new IllegalArgumentException("Invalid editor category window");
            var values = new ArrayList<String>(window.count());
            for (int i = 0; i < window.count(); i++) values.add(in.readUtf(CartographyLimits.NAME_LENGTH));
            return new CategoryPage(window.offset(), window.total(), List.copyOf(values));
        });
    }

    private static byte[] writeGraph(LinkGraph graph, List<String> pages) {
        var ordinals = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < pages.size(); i++) ordinals.put(pages.get(i), i);
        var reachable = pages.stream().filter(graph.reachable()::contains).toList();
        var pairs = graph.pairs().stream().filter(pair -> ordinals.containsKey(pair.sourcePageId())
                && (pair.targetPageId().isEmpty() || ordinals.containsKey(pair.targetPageId()))).toList();
        return encodeEditor(out -> {
            out.writeVarInt(pages.size());
            for (var id : pages) out.writeUtf(id, CartographyLimits.ID_LENGTH);
            out.writeVarInt(reachable.size());
            for (var id : reachable) out.writeByte(ordinals.get(id));
            out.writeVarInt(pairs.size());
            for (var pair : pairs) {
                out.writeByte(ordinals.get(pair.sourcePageId())).writeByte(ordinals.getOrDefault(pair.targetPageId(), -1));
                out.writeVarInt(pair.count());
            }
        });
    }

    public static LinkGraph readGraph(byte[] bytes, Graph requested) {
        return decode(bytes, in -> {
            int pageCount = MapElementCodec.count(in, EditorCartographyQueries.MAX_GRAPH_PAGES);
            var pages = new ArrayList<String>(pageCount);
            for (int index = 0; index < pageCount; index++) pages.add(in.readUtf(CartographyLimits.ID_LENGTH));
            if (!pages.equals(requested.pages())) throw new IllegalArgumentException("Invalid editor graph page scope");

            int reachable = MapElementCodec.count(in, pageCount);
            var ids = new HashSet<String>();
            for (int index = 0; index < reachable; index++) {
                int ordinal = in.readUnsignedByte();
                if (ordinal >= pages.size() || !ids.add(pages.get(ordinal))) throw new IllegalArgumentException("Invalid graph reachability");
            }
            int count = MapElementCodec.count(in, pageCount * (pageCount + 1));
            var pairs = new ArrayList<LinkPair>(count);
            for (int index = 0; index < count; index++) {
                int source = in.readByte(), target = in.readByte();
                if (source < 0 || source >= pages.size() || target < -1 || target >= pages.size())
                    throw new IllegalArgumentException("Invalid editor graph endpoint");
                int links = MapElementCodec.count(in, Integer.MAX_VALUE);
                if (links == 0) throw new IllegalArgumentException("Invalid editor graph count");
                pairs.add(new LinkPair(pages.get(source), target < 0 ? "" : pages.get(target), links));
            }
            return new LinkGraph(List.copyOf(pairs), Set.copyOf(ids));
        });
    }

    private static <T> byte[] writeRows(int offset, int total, List<T> rows, BiConsumer<FriendlyByteBuf, T> write) {
        return encodeEditor(out -> {
            writeWindow(out, offset, total, rows.size());
            for (var row : rows) write.accept(out, row);
        });
    }

    private static byte[] writeLinks(LinkPage page) {
        return writeRows(page.offset(), page.total(), page.rows(), (out, row) -> {
            out.writeUtf(row.sourcePageId(), CartographyLimits.ID_LENGTH);
            out.writeUtf(row.targetPageId(), CartographyLimits.ID_LENGTH);
            out.writeUtf(row.sourceName(), CartographyLimits.NAME_LENGTH);
            out.writeUtf(row.targetName(), CartographyLimits.NAME_LENGTH);
            out.writeUtf(row.hotspotId(), CartographyLimits.ID_LENGTH);
            out.writeUtf(row.label(), CartographyLimits.NAME_LENGTH);
            MapElementCodec.point(out, row.focus());
            out.writeInt(row.priority());
            out.writeBoolean(row.reciprocal());
        });
    }

    public static LinkPage readLinks(byte[] bytes, Links request) {
        return decode(bytes, in -> {
            var window = RowWindow.read(in, EditorCartographyQueries.MAX_LINKS, request.limit());
            if (!window.matches(request.offset(), request.limit(), true)) throw new IllegalArgumentException("Invalid editor link window");
            var rows = new ArrayList<LinkRow>(window.count());
            for (int i = 0; i < window.count(); i++) {
                String source = in.readUtf(CartographyLimits.ID_LENGTH);
                String target = in.readUtf(CartographyLimits.ID_LENGTH);
                String sourceName = in.readUtf(CartographyLimits.NAME_LENGTH);
                String targetName = in.readUtf(CartographyLimits.NAME_LENGTH);
                String id = in.readUtf(CartographyLimits.ID_LENGTH);
                if (!CartographyValidator.validId(source) || !CartographyValidator.validId(target) || !CartographyValidator.validId(id))
                    throw new IllegalArgumentException("Invalid editor link identity");
                rows.add(new LinkRow(source, target, sourceName, targetName, id, in.readUtf(CartographyLimits.NAME_LENGTH),
                    MapElementCodec.point(in), in.readInt(), in.readBoolean()));
            }
            return new LinkPage(window.offset(), window.total(), List.copyOf(rows));
        });
    }

    private static byte[] writeInbound(InboundPage page) {
        return writeRows(page.offset(), page.total(), page.rows(), (out, row) -> {
            out.writeUtf(row.sourcePageId(), CartographyLimits.ID_LENGTH);
            MapHotspotCodec.write(out, row.hotspot());
        });
    }

    public static InboundPage readInbound(byte[] bytes, String target, Inbound request) {
        return decode(bytes, in -> {
            int limit = EditorCartographyPages.MAX_ROWS;
            var window = RowWindow.read(in, EditorCartographyQueries.MAX_LINKS, limit);
            if (!window.matches(request.offset(), limit, false)) throw new IllegalArgumentException("Invalid editor inbound link window");
            var rows = new ArrayList<InboundLink>(window.count());
            for (int i = 0; i < window.count(); i++) {
                String source = in.readUtf(CartographyLimits.ID_LENGTH);
                var hotspot = MapHotspotCodec.read(in);
                if (!CartographyValidator.validId(source) || source.equals(target)
                        || !(hotspot.action() instanceof OpenPage link) || !link.pageId().equals(target))
                    throw new IllegalArgumentException("Invalid editor inbound link");
                rows.add(new InboundLink(source, hotspot));
            }
            return new InboundPage(window.offset(), window.total(), List.copyOf(rows));
        });
    }

    private static byte[] writeRegions(MapPage page, Regions request) {
        var regions = page.worldRegions();
        int start = Math.min(request.offset(), regions.size());
        int count = Math.min(EditorCartographyPages.MAX_ROWS, regions.size() - start);
        return encodeEditor(out -> {
            writeWindow(out, start, regions.size(), count);
            for (int i = start; i < start + count; i++) MapWorldRegionCodec.writeRegion(out, regions.get(i));
        });
    }

    public static RegionPage readRegions(byte[] bytes, Regions request) {
        return decode(bytes, in -> {
            int limit = EditorCartographyPages.MAX_ROWS;
            var window = RowWindow.read(in, Integer.MAX_VALUE, limit);
            if (!window.matches(request.offset(), limit, false)) throw new IllegalArgumentException("Invalid editor region window");
            var regions = new ArrayList<MapWorldRegion>(window.count());
            for (int i = 0; i < window.count(); i++) regions.add(MapWorldRegionCodec.readRegion(in));
            return new RegionPage(window.offset(), window.total(), List.copyOf(regions));
        });
    }

    private static byte[] writePosition(CartographyDefinition book, String pageId, Position position) {
        String resolved = MapPageResolver.resolveOnOpen(book, pageId, position.x(), position.y(), position.z());
        var presence = book.indexedPages().presence(pageId, position.x(), position.y(), position.z());
        String preview = "";
        if (position.replacement() != null) {
            var changed = CartographyEdits.putRegion(book.page(pageId), position.replacement());
            preview = MapPageResolver.resolveWithRegionPage(book, pageId, position.x(), position.y(), position.z(), changed);
        }
        var resolvedHeader = EditorCartographyPagesCodec.headerRow(book, book.page(resolved));
        var previewHeader = preview.isEmpty() ? null : EditorCartographyPagesCodec.headerRow(book, book.page(preview));
        return encodeEditor(out -> {
            out.writeEnum(presence);
            EditorCartographyPagesCodec.writeHeader(out, resolvedHeader);
            EditorCartographyPagesCodec.writeHeader(out, previewHeader);
        });
    }

    public static PositionResult readPosition(byte[] bytes) {
        return decode(bytes, in -> {
            var presence = in.readEnum(MapPlayerMarker.Presence.class);
            var resolved = EditorCartographyPagesCodec.readHeader(in);
            var preview = EditorCartographyPagesCodec.readHeader(in);
            if (resolved == null) throw new IllegalArgumentException("Invalid editor resolved page");
            return new PositionResult(resolved.page().id(), presence, preview == null ? null : preview.page().id(), resolved, preview);
        });
    }

    private static byte[] writeLookup(MapPage page, Lookup lookup) {
        return encodeEditor(out -> {
            var value = switch (lookup.kind()) {
                case LABEL -> byId(page.drawing().elements(), lookup.id(), MapElement::id);
                case HOTSPOT -> byId(page.hotspots(), lookup.id(), MapHotspot::id);
                case REGION -> byId(page.worldRegions(), lookup.id(), MapWorldRegion::id);
            };
            out.writeBoolean(value != null);
            switch (value) {
                case MapElement element -> MapElementCodec.write(out, element);
                case MapHotspot hotspot -> MapHotspotCodec.write(out, hotspot);
                case MapWorldRegion region -> MapWorldRegionCodec.writeRegion(out, region);
                case null -> {}
                default -> throw new AssertionError();
            }
        });
    }

    public static ObjectResult readLookup(byte[] bytes, Lookup lookup) {
        return decode(bytes, in -> {
            Object value = in.readBoolean() ? switch (lookup.kind()) {
                case LABEL -> MapElementCodec.read(in);
                case HOTSPOT -> MapHotspotCodec.read(in);
                case REGION -> MapWorldRegionCodec.readRegion(in);
            } : null;
            String identity = switch (value) {
                case MapElement element -> element.id();
                case MapHotspot hotspot -> hotspot.id();
                case MapWorldRegion region -> region.id();
                case null -> lookup.id();
                default -> throw new AssertionError();
            };
            if (!lookup.id().equals(identity)) throw new IllegalArgumentException("Editor cartography object does not match its request");
            return new ObjectResult(value);
        });
    }


    private static <T> T decode(byte[] bytes, Function<FriendlyByteBuf, T> read) {
        return CartographyPayloadBuffer.decode(bytes, "Trailing editor cartography query reply", read);
    }

    private static <T> T byId(List<T> rows, String id, Function<? super T, String> identity) {
        var indexed = CartographyRows.freeze(rows, identity);
        int position = indexed.indexOfId(id);
        return position < 0 ? null : indexed.get(position);
    }
}
