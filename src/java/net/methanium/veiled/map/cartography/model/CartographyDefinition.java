package net.methanium.veiled.map.cartography.model;

import java.util.*;

public record CartographyDefinition(String basePageId, boolean automaticPageSelection,
        PageFallback fallback, List<MapPage> pages, Map<String, Integer> palette) {
    public CartographyDefinition { pages = List.copyOf(pages); palette = palette == null ? Map.of() : Map.copyOf(palette); }
    public CartographyDefinition(String basePageId, boolean automaticPageSelection, PageFallback fallback, List<MapPage> pages) {
        this(basePageId, automaticPageSelection, fallback, pages, Map.of());
    }
    public enum PageFallback { BASE_PAGE, LAST_OPENED }

    public MapPage page(String id) {
        return pages.stream().filter(page -> java.util.Objects.equals(page.id(), id)).findFirst().orElse(null);
    }
}
