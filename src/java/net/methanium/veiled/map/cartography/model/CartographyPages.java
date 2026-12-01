package net.methanium.veiled.map.cartography.model;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.ToIntFunction;

public abstract class CartographyPages extends AbstractList<MapPage> {
    public record Connection(String pageId, MapPoint focus, boolean outgoing, String label) {}

    public record ConnectionWindow(int offset, int total, List<Connection> rows) {
        public ConnectionWindow {
            rows = List.copyOf(rows);
        }
    }

    private final CartographyPageSection section;
    private final ToIntFunction<String> ordinals;
    private Set<CartographyReadLease.Backing> backings = Set.of();

    protected CartographyPages(List<MapPage> pages) {
        this(CartographyPageSection.build(pages, 0, pages.size()), ordinalLookup(pages));
    }

    protected CartographyPages(CartographyPageSection section, ToIntFunction<String> ordinals) {
        this.section = section;
        this.ordinals = ordinals;
    }

    public static CartographyPages indexed(int count, CartographyPageSection.PageSource source, ToIntFunction<String> ordinals) {
        return new CartographyPageIndex(CartographyPageSection.indexed(count, source), ordinals);
    }

    private static ToIntFunction<String> ordinalLookup(List<MapPage> pages) {
        var ordinals = pageOrdinals(pages);
        return id -> ordinals.getOrDefault(id, -1);
    }

    protected static Map<String, Integer> pageOrdinals(List<MapPage> pages) {
        var byId = new HashMap<String, Integer>();
        for (int ordinal = 0; ordinal < pages.size(); ordinal++) {
            byId.putIfAbsent(pages.get(ordinal).id(), ordinal);
        }
        return byId;
    }

    final synchronized Set<CartographyReadLease.Backing> backings() {
        return backings;
    }

    final synchronized void bindBackings(Set<CartographyReadLease.Backing> source) {
        if (backings.isEmpty()) backings = source;
    }

    @Override
    public final MapPage get(int index) {
        return section.page(Objects.checkIndex(index, size()));
    }

    @Override
    public final int size() {
        return section == null ? 0 : section.count();
    }

    public final CartographyPageSection section() { return section; }

    public final List<MapPage> window(int first, int limit) {
        if (first < 0 || first > size() || limit < 1) throw new IllegalArgumentException("Invalid cartography page window");
        return List.copyOf(subList(first, first + Math.min(limit, size() - first)));
    }

    public final Optional<List<Integer>> changedOrdinals(CartographyPages before) {
        if (before.ordinals != ordinals) return Optional.empty();

        var changed = new ArrayList<Integer>();
        CartographyPageSection.changedOrdinals(before.section, section, 0, changed);
        return Optional.of(List.copyOf(changed));
    }

    @Override
    public final boolean equals(Object other) {
        if (other instanceof CartographyPages pages) return CartographyPageSection.samePages(section, pages.section);
        return super.equals(other);
    }

    public final CartographyPages replacePage(MapPage replacement) {
        int ordinal = pageOrdinal(replacement.id());
        if (ordinal < 0) throw new IllegalArgumentException("Unknown cartography page");
        var next = section.replace(ordinal, replacement);
        if (next == section) return this;
        var pages = new CartographyPageIndex(next, ordinals);
        pages.bindBackings(backings());
        return pages;
    }

    public final int pageOrdinal(String id) {
        return ordinals.applyAsInt(id);
    }

    public final MapPage page(String id) {
        int ordinal = pageOrdinal(id);
        if (ordinal < 0) return null;
        var page = get(ordinal);
        if (!Objects.equals(id, page.id())) throw new IllegalStateException("Cartography page index identity mismatch");
        return page;
    }

    public final MapPlayerMarker.Presence presence(String pageId, double x, double y, double z) {
        int ordinal = pageOrdinal(pageId);
        if (ordinal < 0 || get(ordinal).worldRegions().isEmpty()) return MapPlayerMarker.Presence.UNCONFIGURED;
        return containsRegion(ordinal, x, y, z) ? MapPlayerMarker.Presence.INSIDE : MapPlayerMarker.Presence.OUTSIDE;
    }

    protected abstract boolean containsRegion(int page, double x, double y, double z);

    public final String matchingPage(String lastPageId, double x, double y, double z) {
        return matchingPage(lastPageId, x, y, z, null);
    }

    public abstract String matchingPage(String lastPageId, double x, double y, double z, MapPage replacement);

    public abstract ConnectionWindow connections(String pageId, int offset, int limit);
}
