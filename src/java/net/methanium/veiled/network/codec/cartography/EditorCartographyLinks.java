package net.methanium.veiled.network.codec.cartography;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction.OpenPage;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.InboundLink;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.InboundPage;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.LinkGraph;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.LinkPage;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.LinkPair;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.LinkRow;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Inbound;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Links;

final class EditorCartographyLinks {
    private record Pair(String source, String target) {}
    private record AuthoredLink(MapPage source, MapHotspot hotspot, OpenPage action) {}
    private record Position(int page, int row) {}

    private static final class Positions {
        private final Map<Integer, BitSet> pages = new LinkedHashMap<>();
        private int size;

        void add(Position position) {
            pages.computeIfAbsent(position.page(), ignored -> new BitSet()).set(position.row());
            size = Math.incrementExact(size);
        }

        void forEach(Consumer<Position> use) {
            pages.forEach((page, rows) -> {
                for (int row = rows.nextSetBit(0); row >= 0; row = rows.nextSetBit(row + 1)) {
                    use.accept(new Position(page, row));
                }
            });
        }

        <T> List<T> window(int offset, int count, Function<Position, T> read) {
            var result = new ArrayList<T>(count);
            for (var page : pages.entrySet()) {
                var rows = page.getValue();
                int size = rows.cardinality();
                if (offset >= size) {
                    offset -= size;
                    continue;
                }

                int row = rows.nextSetBit(0);
                for (int skipped = 0; skipped < offset; skipped++) row = rows.nextSetBit(row + 1);
                for (; row >= 0 && result.size() < count; row = rows.nextSetBit(row + 1)) {
                    result.add(read.apply(new Position(page.getKey(), row)));
                }
                if (result.size() == count) break;
                offset = 0;
            }
            return List.copyOf(result);
        }
    }

    private WeakReference<CartographyDefinition> document = new WeakReference<>(null);
    private LinkGraph graph;
    private Set<Pair> edges = Set.of();
    private Positions authored;
    private Map<String, Positions> inbound = Map.of();
    private String search;
    private Positions matching;

    LinkGraph graph(CartographyDefinition book) {
        if (document.get() == book && graph != null) return graph;

        var pairs = new LinkedHashMap<Pair, Integer>();
        var positions = new Positions();
        var incoming = new HashMap<String, Positions>();
        for (int ordinal = 0; ordinal < book.pages().size(); ordinal++) {
            var page = book.pages().get(ordinal);
            int row = 0;
            for (var hotspot : page.hotspots()) {
                if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                var position = new Position(ordinal, row++);
                if (!(hotspot.action() instanceof OpenPage link)) continue;
                positions.add(position);

                boolean targetExists = book.page(link.pageId()) != null;
                if (targetExists && !page.id().equals(link.pageId())) {
                    incoming.computeIfAbsent(link.pageId(), ignored -> new Positions()).add(position);
                }
                pairs.merge(new Pair(page.id(), targetExists ? link.pageId() : ""), 1, Math::addExact);
            }
        }

        var bySource = new HashMap<String, List<String>>();
        var summary = new ArrayList<LinkPair>(pairs.size());
        pairs.forEach((pair, count) -> {
            summary.add(new LinkPair(pair.source(), pair.target(), count));
            if (!pair.target().isEmpty()) bySource.computeIfAbsent(pair.source(), ignored -> new ArrayList<>()).add(pair.target());
        });

        var reachable = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        pending.add(book.basePageId());
        while (!pending.isEmpty()) {
            String next = pending.removeFirst();
            if (reachable.add(next)) pending.addAll(bySource.getOrDefault(next, List.of()));
        }

        graph = new LinkGraph(List.copyOf(summary), Set.copyOf(reachable));
        edges = Set.copyOf(pairs.keySet());
        authored = positions;
        inbound = incoming;
        document = new WeakReference<>(book);
        search = "";
        matching = authored;
        return graph;
    }

    LinkPage links(CartographyDefinition book, Links query) {
        graph(book);
        String text = query.search().toLowerCase(Locale.ROOT);
        if (!text.equals(search)) {
            matching = text.isEmpty() ? authored : match(book, text);
            search = text;
        }

        int total = matching.size;
        int offset = Math.min(query.offset(), Math.max(0, total - query.limit()));
        int count = Math.min(query.limit(), total - offset);
        return new LinkPage(offset, total, matching.window(offset, count, key -> link(book, key)));
    }

    InboundPage inbound(CartographyDefinition book, String target, Inbound query) {
        graph(book);
        var entries = inbound.get(target);
        if (entries == null) return new InboundPage(0, 0, List.of());

        int total = entries.size;
        int offset = Math.min(query.offset(), total);
        int count = Math.min(EditorCartographyPages.MAX_ROWS, total - offset);
        return new InboundPage(offset, total, entries.window(offset, count, key -> {
            var link = at(book, key);
            return new InboundLink(link.source().id(), link.hotspot());
        }));
    }

    private Positions match(CartographyDefinition book, String query) {
        var matches = new Positions();
        authored.forEach(key -> {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            var link = at(book, key);
            var target = book.page(link.action().pageId());
            String text = link.source().displayName() + " " + link.hotspot().label() + " "
                + (target == null ? "?" : target.displayName());
            if (text.toLowerCase(Locale.ROOT).contains(query)) matches.add(key);
        });
        return matches;
    }

    private LinkRow link(CartographyDefinition book, Position key) {
        var link = at(book, key);
        String source = link.source().id(), target = link.action().pageId();
        var hotspot = link.hotspot();
        boolean reciprocal = edges.contains(new Pair(target, source));
        var destination = book.page(target);
        return new LinkRow(source, target, link.source().displayName(), destination == null ? "?" : destination.displayName(),
            hotspot.id(), hotspot.label(), link.action().focus(), hotspot.priority(), reciprocal);
    }

    private static AuthoredLink at(CartographyDefinition book, Position position) {
        var source = book.pages().get(position.page());
        var hotspot = source.hotspots().get(position.row());
        return new AuthoredLink(source, hotspot, (OpenPage) hotspot.action());
    }
}
