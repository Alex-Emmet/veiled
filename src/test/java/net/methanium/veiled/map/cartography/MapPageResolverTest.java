package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapPageResolverTest {
    private static final MapWorldRegion LOW = new MapWorldRegion("low", -10, 0, -10, 10, 10, 10, 1);
    private static final MapWorldRegion HIGH = new MapWorldRegion("high", -10, 10, -10, 10, 20, 10, 2);
    private final MapPage base = CartographyEdits.regions(CartographyFixtures.page("base"), List.of(LOW));
    private final MapPage tower = CartographyEdits.regions(CartographyFixtures.page("tower"), List.of(HIGH,
        new MapWorldRegion("other_tower", 100, 10, 100, 110, 20, 110, 2)));

    @Test void resolvesHalfOpenWorldVolumesAndSeveralRegionsPerPage() {
        var book = new CartographyDefinition("base", true, CartographyDefinition.PageFallback.BASE_PAGE, List.of(base, tower));
        assertEquals("tower", MapPageResolver.resolveOnOpen(book, null, 0, 10, 0));
        assertEquals("base", MapPageResolver.resolveOnOpen(book, "tower", 0, 9.9, 0));
        assertEquals("tower", MapPageResolver.resolveOnOpen(book, null, 105, 19.9, 105));
        assertEquals("base", MapPageResolver.resolveOnOpen(book, null, 105, 20, 105));
        assertEquals("base", MapPageResolver.resolveOnOpen(book, null, 10, 10, 0));
        assertEquals(List.of(HIGH, tower.worldRegions().get(1)), tower.worldRegions());
    }
    @Test void disabledSelectionIgnoresRegionsAndFallbackRequiresExistingLastPage() {
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(base, tower));
        assertEquals("base", MapPageResolver.resolveOnOpen(book, "tower", 0, 15, 0));
        book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.LAST_OPENED, List.of(base, tower));
        assertEquals("tower", MapPageResolver.resolveOnOpen(book, "tower", 0, 5, 0));
        assertEquals("base", MapPageResolver.resolveOnOpen(book, "deleted", 0, 15, 0));
        assertEquals("base", MapPageResolver.resolveOnOpen(book, null, 0, 15, 0));
    }
    @Test void priorityThenPreviousPageThenStableIdBreakTies() {
        MapPage a = CartographyEdits.regions(CartographyFixtures.page("a"), List.of(LOW));
        MapPage b = CartographyEdits.regions(CartographyFixtures.page("b"), List.of(LOW));
        var book = new CartographyDefinition("base", true, CartographyDefinition.PageFallback.BASE_PAGE, List.of(base, b, a));
        assertEquals("a", MapPageResolver.resolveOnOpen(book, null, 0, 5, 0));
        assertEquals("b", MapPageResolver.resolveOnOpen(book, "b", 0, 5, 0));
        b = CartographyEdits.regions(b, List.of(new MapWorldRegion("priority", -10, 0, -10, 10, 10, 10, 3)));
        book = new CartographyDefinition("base", true, book.fallback(), List.of(base, a, b));
        assertEquals("b", MapPageResolver.resolveOnOpen(book, "a", 0, 5, 0));
    }
}
