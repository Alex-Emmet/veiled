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
import java.util.function.IntFunction;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction.OpenPage;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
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
    private static final int PAGE_STRIDE = CartographyLimits.HOTSPOTS;

    private record Pair(String source, String target) {}
    private record AuthoredLink(MapPage source, MapHotspot hotspot, OpenPage action) {}

    private WeakReference<CartographyDefinition> document = new WeakReference<>(null);
    private LinkGraph graph;
    private Set<Pair> edges = Set.of();
    private BitSet authored;
    private Map<String, BitSet> inbound = Map.of();
    private String search;
    private BitSet matching;

    LinkGraph graph(CartographyDefinition book) {
        if (document.get() == book && graph != null) return graph;

        var pairs = new LinkedHashMap<Pair, Integer>();
        var positions = new BitSet();
        var incoming = new HashMap<String, BitSet>();
        for (int ordinal = 0; ordinal < book.pages().size(); ordinal++) {
            var page = book.pages().get(ordinal);
            if (page.hotspots().size() > PAGE_STRIDE) throw new IllegalArgumentException("Too many cartography links on a page");
            int row = 0;
            for (var hotspot : page.hotspots()) {
                int key = ordinal * PAGE_STRIDE + row++;
                if (!(hotspot.action() instanceof OpenPage link)) continue;
                positions.set(key);

                boolean targetExists = book.page(link.pageId()) != null;
                if (targetExists && !page.id().equals(link.pageId())) {
                    incoming.computeIfAbsent(link.pageId(), ignored -> new BitSet()).set(key);
                }
                pairs.merge(new Pair(page.id(), targetExists ? link.pageId() : ""), 1, Integer::sum);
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

        int total = matching.cardinality();
        int offset = Math.min(query.offset(), Math.max(0, total - query.limit()));
        int count = Math.min(query.limit(), total - offset);
        return new LinkPage(offset, total, window(matching, offset, count, key -> link(book, key)));
    }

    InboundPage inbound(CartographyDefinition book, String target, Inbound query) {
        graph(book);
        var entries = inbound.get(target);
        if (entries == null) return new InboundPage(0, 0, List.of());

        int total = entries.cardinality();
        int offset = Math.min(query.offset(), total);
        int count = Math.min(EditorCartographyPages.MAX_ROWS, total - offset);
        return new InboundPage(offset, total, window(entries, offset, count, key -> {
            var link = at(book, key);
            return new InboundLink(link.source().id(), link.hotspot());
        }));
    }

    private BitSet match(CartographyDefinition book, String query) {
        var matches = new BitSet();
        for (int key = authored.nextSetBit(0); key >= 0; key = authored.nextSetBit(key + 1)) {
            var link = at(book, key);
            var target = book.page(link.action().pageId());
            String text = link.source().displayName() + " " + link.hotspot().label() + " "
                + (target == null ? "?" : target.displayName());
            if (text.toLowerCase(Locale.ROOT).contains(query)) matches.set(key);
        }
        return matches;
    }

    private LinkRow link(CartographyDefinition book, int key) {
        var link = at(book, key);
        String source = link.source().id(), target = link.action().pageId();
        var hotspot = link.hotspot();
        boolean reciprocal = edges.contains(new Pair(target, source));
        return new LinkRow(source, target, hotspot.id(), hotspot.label(), link.action().focus(), hotspot.priority(), reciprocal);
    }

    private static AuthoredLink at(CartographyDefinition book, int key) {
        var source = book.pages().get(key / PAGE_STRIDE);
        var hotspot = source.hotspots().get(key % PAGE_STRIDE);
        return new AuthoredLink(source, hotspot, (OpenPage) hotspot.action());
    }

    private static <T> List<T> window(BitSet selected, int offset, int count, IntFunction<T> row) {
        int next = selected.nextSetBit(0);
        for (int i = 0; i < offset; i++) next = selected.nextSetBit(next + 1);
        var result = new ArrayList<T>(count);
        for (int i = 0; i < count; i++) {
            result.add(row.apply(next));
            next = selected.nextSetBit(next + 1);
        }
        return List.copyOf(result);
    }
}
