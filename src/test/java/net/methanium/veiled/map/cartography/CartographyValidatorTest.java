package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CartographyValidatorTest {
    private final CartographyValidator validator = new CartographyValidator();
    private CartographyDefinition withPage(MapPage page) {
        return new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
    }
    private boolean has(CartographyDefinition book, String code) {
        return validator.validate(book).issues().stream().anyMatch(issue -> issue.code().equals("cartography." + code));
    }
    @Test void absenceIsValidAndPagesCanFormCyclesWithoutRegions() {
        assertTrue(validator.validate(null).issues().isEmpty());
        assertTrue(validator.validate(CartographyFixtures.book()).valid());
        assertFalse(has(CartographyFixtures.book(), "unreachable"));
    }
    @Test void authoredCollectionsCanExceedHistoricalFormatLimits() {
        var page = CartographyFixtures.page("base");
        var pages = IntStream.rangeClosed(0, CartographyLimits.PAGES)
            .mapToObj(index -> CartographyFixtures.page("page_" + index)).toList();
        var book = new CartographyDefinition("page_0", false, CartographyDefinition.PageFallback.BASE_PAGE, pages);
        assertTrue(validator.validate(book).valid());

        var elements = IntStream.rangeClosed(0, CartographyLimits.ELEMENTS).<MapElement>mapToObj(index ->
            new MapElement.Label("element_" + index, new MapPoint(1, 1), "Label", 0xFF000000)).toList();
        assertTrue(validator.validate(withPage(CartographyEdits.elements(page, elements))).valid());

        var hotspots = IntStream.rangeClosed(0, CartographyLimits.HOTSPOTS).mapToObj(index -> new MapHotspot(
            "stairs_" + index, "Stairs", CartographyFixtures.polygon(), 0, new MapHotspotAction.OpenPage("base", new MapPoint(10, 10)))).toList();
        assertTrue(validator.validate(withPage(CartographyEdits.hotspots(page, hotspots))).valid());

        var regions = IntStream.rangeClosed(0, CartographyLimits.WORLD_REGIONS).mapToObj(index ->
            new MapWorldRegion("region_" + index, index, 0, 0, index + 1, 1, 1, 0)).toList();
        assertTrue(validator.validate(withPage(CartographyEdits.regions(page, regions))).valid());
    }

    @Test void rasterCoordinatesAndPolygonVertexCountsRemainBounded() {
        assertThrows(IllegalArgumentException.class, () -> new PixelSpan(CartographyLimits.PAGE_DIMENSION, 0, 1, 0xFF000000));
        var polygon = IntStream.rangeClosed(0, CartographyLimits.POLYGON_VERTICES)
            .mapToObj(index -> new MapPoint(100 + 20 * Math.cos(index), 100 + 20 * Math.sin(index))).toList();
        assertFalse(CartographyValidator.validHotspot(new MapHotspot("stairs", "Stairs", polygon, 0,
            new MapHotspotAction.OpenPage("base", new MapPoint(10, 10)))));
    }
    @Test void namesDimensionsLabelsAndCoordinatesAreBounded() {
        var page = CartographyFixtures.page("base");
        assertTrue(has(withPage(CartographyEdits.rename(page, "a".repeat(CartographyLimits.NAME_LENGTH + 1))), "name"));
        assertTrue(has(withPage(new MapPage(page.id(), page.displayName(), CartographyLimits.PAGE_DIMENSION + 1, 512, page.projection(), page.drawing(), List.of(), List.of())), "dimensions"));
        assertFalse(CartographyValidator.validElement(new MapElement.Label("label", new MapPoint(1, 1), "a".repeat(CartographyLimits.LABEL_LENGTH + 1), 0xFF000000)));
        assertFalse(CartographyValidator.validElement(new MapElement.Label("label", new MapPoint(Double.NaN, 1), "a", 0xFF000000)));
        assertTrue(has(withPage(CartographyEdits.elements(page, List.of(new MapElement.Label("clipped", new MapPoint(-1, 1), "a", 0xFF000000)))), "element"));
    }
    @Test void labelAnchorsMustRemainInsideThePageIncludingAfterResize() {
        var page = CartographyFixtures.page("base");
        var label = new MapElement.Label("label", new MapPoint(page.width(), 20), "Wide", 0xFF000000);
        assertTrue(CartographyValidator.validElement(label));
        assertTrue(CartographyValidator.validElement(page, label));
        var previous = withPage(CartographyEdits.elements(page, List.of(label)));
        var smaller = new MapPage(page.id(), page.displayName(), 10, page.height(), page.projection(),
            previous.page(page.id()).drawing(), page.hotspots(), page.worldRegions());
        assertFalse(CartographyValidator.validElement(smaller, label));
        assertThrows(RuntimeException.class, () -> CartographyValidator.requireValidMutation(previous, withPage(smaller)));
    }
    @Test void duplicateIdsBrokenLinksAndFocusArePublicationErrors() {
        var page = CartographyFixtures.page("base");
        assertTrue(has(new CartographyDefinition("missing", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page)), "base"));
        assertTrue(has(new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page, page)), "id"));
        var hotspot = new MapHotspot("stairs", "Stairs", CartographyFixtures.polygon(), 0, new MapHotspotAction.OpenPage("missing", new MapPoint(1, 1)));
        assertTrue(has(withPage(CartographyEdits.hotspots(page, List.of(hotspot))), "link"));
        hotspot = new MapHotspot("stairs", "Stairs", hotspot.polygon(), 0, new MapHotspotAction.OpenPage("base", new MapPoint(513, 1)));
        assertTrue(has(withPage(CartographyEdits.hotspots(page, List.of(hotspot))), "focus"));
        assertTrue(has(withPage(CartographyEdits.elements(page, List.of(page.drawing().elements().getFirst(), page.drawing().elements().getFirst()))), "id"));
    }
    @Test void duplicateLabelIdsAcrossStorageBlocksAreRejected() {
        var page = CartographyFixtures.page("base");
        var labels = IntStream.range(0, 72).<MapElement>mapToObj(index ->
            new MapElement.Label("label_" + index % 71, new MapPoint(1, 1), "Label", 0xFF000000)).toList();

        var issues = validator.validate(withPage(CartographyEdits.elements(page, labels))).issues();

        assertTrue(issues.stream().anyMatch(issue -> issue.code().equals("cartography.id")
            && issue.path().equals("cartography.pages[0].drawing.elements[71].id")));
    }
    @Test void regionOverlapUsesFirstPriorRegionInDocumentOrder() {
        var first = new MapWorldRegion("first", 8, 0, 0, 12, 4, 4, 0);
        var second = new MapWorldRegion("second", 0, 0, 0, 4, 4, 4, 0);
        var otherPage = new MapWorldRegion("other", 2, 0, 0, 10, 4, 4, 0);
        var base = CartographyEdits.regions(CartographyFixtures.page("base"), List.of(first, second));
        var bridge = CartographyEdits.regions(CartographyFixtures.page("bridge"), List.of(otherPage));
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(base, bridge));

        var overlaps = validator.validate(book).issues().stream().filter(issue -> issue.code().equals("cartography.overlap"))
            .map(issue -> issue.path()).toList();

        assertEquals(List.of("cartography.pages[0].worldRegions[0]", "cartography.pages[1].worldRegions[0]"), overlaps);
    }
}
