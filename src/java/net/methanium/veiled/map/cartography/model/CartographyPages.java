package net.methanium.veiled.map.cartography.model;

import java.util.AbstractList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public abstract class CartographyPages extends AbstractList<MapPage> {
    public record Connection(String pageId, MapPoint focus, boolean outgoing, String label) {}

    public record ConnectionWindow(int offset, int total, List<Connection> rows) {
        public ConnectionWindow {
            rows = List.copyOf(rows);
        }
    }

    private final CartographyPageSection section;
    private final Map<String, Integer> ordinals;

    protected CartographyPages(List<MapPage> pages) {
        section = CartographyPageSection.build(pages, 0, pages.size());
        ordinals = java.util.Collections.unmodifiableMap(pageOrdinals(pages));
    }

    CartographyPages(CartographyPageSection section, Map<String, Integer> ordinals) {
        this.section = section;
        this.ordinals = ordinals;
    }

    protected static Map<String, Integer> pageOrdinals(List<MapPage> pages) {
        var byId = new HashMap<String, Integer>();
        for (int ordinal = 0; ordinal < pages.size(); ordinal++) {
            byId.putIfAbsent(pages.get(ordinal).id(), ordinal);
        }
        return byId;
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

    @Override
    public final boolean equals(Object other) {
        if (other instanceof CartographyPages pages) return CartographyPageSection.samePages(section, pages.section);
        return super.equals(other);
    }

    public final CartographyPages replacePage(MapPage replacement) {
        int ordinal = pageOrdinal(replacement.id());
        if (ordinal < 0) throw new IllegalArgumentException("Unknown cartography page");
        var next = section.replace(ordinal, replacement);
        return next == section ? this : new CartographyPageIndex(next, ordinals);
    }

    public final int pageOrdinal(String id) {
        return ordinals.getOrDefault(id, -1);
    }

    public final MapPage page(String id) {
        int ordinal = pageOrdinal(id);
        return ordinal < 0 ? null : get(ordinal);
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
