package net.methanium.veiled.map.cartography.model;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.raster.*;

import java.util.*;

/** Authoritative list splices preserve server-generated IDs and drawing order. */
public record CartographyDelta(String basePageId, boolean automaticPageSelection,
        CartographyDefinition.PageFallback fallback, List<String> pageIds, List<PageChange> changes, Map<String, Integer> palette) {
    public CartographyDelta { pageIds = List.copyOf(pageIds); changes = List.copyOf(changes); palette = Map.copyOf(palette); }
    public CartographyDelta(String basePageId, boolean automaticPageSelection, CartographyDefinition.PageFallback fallback, List<String> pageIds, List<PageChange> changes) {
        this(basePageId, automaticPageSelection, fallback, pageIds, changes, Map.of());
    }
    public record PageChange(MapPage page, int prefix, int removed, boolean hotspotsChanged, boolean regionsChanged, boolean pixelsChanged) {}

    public static CartographyDelta between(CartographyDefinition before, CartographyDefinition after) {
        var changes = new ArrayList<PageChange>();
        for (var page : after.pages()) {
            var old = before.page(page.id());
            if (page.equals(old)) continue;
            var a = old == null ? List.<MapElement>of() : old.drawing().elements();
            var b = page.drawing().elements();
            int prefix = 0, suffix = 0;
            while (prefix < Math.min(a.size(), b.size()) && a.get(prefix).equals(b.get(prefix))) prefix++;
            while (suffix < Math.min(a.size(), b.size()) - prefix
                    && a.get(a.size() - 1 - suffix).equals(b.get(b.size() - 1 - suffix))) suffix++;
            var pixels = page.drawing().pixels().difference(old == null ? PixelLayer.empty() : old.drawing().pixels());
            var drawing = new MapDrawing(pixels, b.subList(prefix, b.size() - suffix));
            changes.add(new PageChange(CartographyEdits.drawing(page, drawing),
                prefix, a.size() - prefix - suffix, old == null || !page.hotspots().equals(old.hotspots()),
                old == null || !page.worldRegions().equals(old.worldRegions()), old == null || !page.drawing().pixels().equals(old.drawing().pixels())));
        }
        return new CartographyDelta(after.basePageId(), after.automaticPageSelection(), after.fallback(),
            after.pages().stream().map(MapPage::id).toList(), changes, after.palette());
    }

    public CartographyDefinition apply(CartographyDefinition before) {
        var pages = new LinkedHashMap<String, MapPage>();
        before.pages().forEach(page -> pages.put(page.id(), page));
        for (var change : changes) {
            var old = pages.get(change.page().id());
            var elements = new ArrayList<>(old == null ? List.<MapElement>of() : old.drawing().elements());
            elements.subList(change.prefix(), change.prefix() + change.removed()).clear();
            elements.addAll(change.prefix(), change.page().drawing().elements());
            var page = change.page();
            pages.put(page.id(), new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(),
                new MapDrawing(change.pixelsChanged() ? (old == null ? PixelLayer.empty() : old.drawing().pixels()).patch(page.drawing().pixels())
                    : Objects.requireNonNull(old).drawing().pixels(), elements), change.hotspotsChanged() ? page.hotspots() : Objects.requireNonNull(old).hotspots(),
                change.regionsChanged() ? page.worldRegions() : Objects.requireNonNull(old).worldRegions()));
        }
        return new CartographyDefinition(basePageId, automaticPageSelection, fallback,
            pageIds.stream().map(id -> Objects.requireNonNull(pages.get(id))).toList(), palette);
    }
}
