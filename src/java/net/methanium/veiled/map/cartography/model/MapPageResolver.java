package net.methanium.veiled.map.cartography.model;

public final class MapPageResolver {
    private MapPageResolver() {}

    public static String resolveOnOpen(CartographyDefinition book, String lastPageId,
            double x, double y, double z) {
        return resolveWithRegionPage(book, lastPageId, x, y, z, null);
    }

    public static String resolveWithRegionPage(CartographyDefinition book, String lastPageId,
            double x, double y, double z, MapPage replacement) {
        if (replacement != null && book.page(replacement.id()) == null) {
            throw new IllegalArgumentException("Unknown cartography page for region preview");
        }
        if (book.automaticPageSelection()) {
            String matching = book.indexedPages().matchingPage(lastPageId, x, y, z, replacement);
            if (matching != null) return matching;
        }
        return book.fallback() == CartographyDefinition.PageFallback.LAST_OPENED
                && lastPageId != null && book.page(lastPageId) != null ? lastPageId : book.basePageId();
    }
}
