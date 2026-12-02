package net.methanium.veiled.map.cartography.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.ToIntFunction;

final class CartographyPageIndex extends CartographyPages {
    private final Object regionLock = new Object();
    private CartographyRegionIndex regions;
    private Map<String, List<Connection>> links;

    CartographyPageIndex(List<MapPage> pages) {
        super(pages);
    }

    CartographyPageIndex(CartographyPageSection section, ToIntFunction<String> ordinals) {
        super(section, ordinals);
    }

    @Override
    public String matchingPage(String lastPageId, double x, double y, double z, MapPage replacement) {
        return regions().match(lastPageId, x, y, z, replacement);
    }

    @Override
    protected boolean containsRegion(int page, double x, double y, double z) {
        return regions().contains(get(page).id(), x, y, z);
    }

    private CartographyRegionIndex regions() {
        synchronized (regionLock) {
            if (regions == null) regions = new CartographyRegionIndex(this);
            return regions;
        }
    }

    @Override
    public ConnectionWindow connections(String pageId, int offset, int limit) {
        var entries = links().getOrDefault(pageId, List.of());
        int start = Math.clamp(offset, 0, Math.max(0, entries.size() - limit));
        return new ConnectionWindow(start, entries.size(), entries.subList(start, start + Math.min(limit, entries.size() - start)));
    }

    private synchronized Map<String, List<Connection>> links() {
        if (links != null) return links;

        var indexed = new HashMap<String, List<Connection>>();
        for (var page : this) {
            for (var hotspot : page.hotspots()) {
                if (Thread.currentThread().isInterrupted()) throw new CancellationException();
                if (!(hotspot.action() instanceof MapHotspotAction.OpenPage link) || page(link.pageId()) == null) continue;
                indexed.computeIfAbsent(page.id(), ignored -> new ArrayList<>())
                    .add(new Connection(link.pageId(), link.focus(), true, hotspot.label()));
                if (!page.id().equals(link.pageId())) {
                    indexed.computeIfAbsent(link.pageId(), ignored -> new ArrayList<>())
                        .add(new Connection(page.id(), MapPolygons.interiorPoint(hotspot.polygon()), false, hotspot.label()));
                }
            }
        }
        links = indexed;
        return links;
    }
}
