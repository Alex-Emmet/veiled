package net.methanium.veiled.map.cartography.model;

import java.util.Comparator;

public final class MapPageResolver {
    private MapPageResolver() {}

    public static String resolveOnOpen(CartographyDefinition book, String lastPageId,
            double x, double y, double z) {
        if (book.automaticPageSelection()) {
            var matching = book.pages().stream().filter(page -> page.worldRegions().stream()
                .anyMatch(region -> region.contains(x, y, z))).min(Comparator
                    .<MapPage>comparingInt(page -> page.worldRegions().stream()
                        .filter(region -> region.contains(x, y, z))
                        .mapToInt(MapWorldRegion::priority).max().orElse(Integer.MIN_VALUE)).reversed()
                    .thenComparing(page -> !page.id().equals(lastPageId))
                    .thenComparing(MapPage::id));
            if (matching.isPresent()) return matching.get().id();
        }
        return book.fallback() == CartographyDefinition.PageFallback.LAST_OPENED
                && lastPageId != null && book.page(lastPageId) != null ? lastPageId : book.basePageId();
    }
}
