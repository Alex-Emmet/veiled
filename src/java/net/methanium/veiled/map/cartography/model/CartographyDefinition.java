package net.methanium.veiled.map.cartography.model;

import java.util.*;

public record CartographyDefinition(String basePageId, boolean automaticPageSelection,
        PageFallback fallback, List<MapPage> pages, Map<String, Integer> palette) {
    public CartographyDefinition {
        if (!(pages instanceof CartographyPages)) pages = new CartographyPageIndex(pages);
        palette = palette == null ? Map.of() : Map.copyOf(palette);
    }
    public CartographyDefinition(String basePageId, boolean automaticPageSelection, PageFallback fallback, List<MapPage> pages) {
        this(basePageId, automaticPageSelection, fallback, pages, Map.of());
    }
    public enum PageFallback { BASE_PAGE, LAST_OPENED }

    public CartographyPages indexedPages() {
        return (CartographyPages) pages;
    }

    public MapPage page(String id) {
        return indexedPages().page(id);
    }
}
