package net.methanium.veiled.map.cartography;

import java.util.List;

public record CartographyDefinition(String basePageId, boolean automaticPageSelection,
        PageFallback fallback, List<MapPage> pages) {
    public CartographyDefinition { pages = List.copyOf(pages); }
    public enum PageFallback { BASE_PAGE, LAST_OPENED }

    public MapPage page(String id) {
        return pages.stream().filter(page -> java.util.Objects.equals(page.id(), id)).findFirst().orElse(null);
    }
}
