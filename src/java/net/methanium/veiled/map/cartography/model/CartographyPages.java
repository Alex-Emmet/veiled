package net.methanium.veiled.map.cartography.model;

import java.util.AbstractList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public abstract class CartographyPages extends AbstractList<MapPage> {
    public record Connection(String pageId, MapPoint focus, boolean outgoing, String label) {}

    public record ConnectionWindow(int offset, int total, List<Connection> rows) {
        public ConnectionWindow {
            rows = List.copyOf(rows);
        }
    }

    private final List<MapPage> pages;
    private final Map<String, Integer> ordinals;

    protected CartographyPages(List<MapPage> pages) {
        this.pages = List.copyOf(pages);
        ordinals = pageOrdinals(this.pages);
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
        return pages.get(index);
    }

    @Override
    public final int size() {
        return pages.size();
    }

    @Override
    public final Iterator<MapPage> iterator() {
        return pages.iterator();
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
