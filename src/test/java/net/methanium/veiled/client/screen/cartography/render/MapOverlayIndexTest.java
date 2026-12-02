package net.methanium.veiled.client.screen.cartography.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.model.MapLabelStyle;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import org.junit.jupiter.api.Test;

final class MapOverlayIndexTest {
    @Test
    void visibleLabelsKeepPriorityAndAuthorOrderAcrossSpatialNodes() {
        var rows = List.of(
            label("first", 85, 30, 10, 0, 1),
            label("left", 15, 20, 20, 0, 1),
            label("second", 30, 50, 10, 0, 1),
            label("zoomed", 45, 35, 25, 3, 5),
            label("below", 40, 180, 50, 0, 1)
        );
        var index = new MapOverlayIndex(rows, MapOverlayIndex.Entry::label);
        var top = new MapPoint(0, 0);
        var bottom = new MapPoint(100, 100);

        assertEquals(List.of(1, 0, 2), index.visible(top, bottom, 1, 1, 9, 1, 512));
        assertEquals(List.of(3), index.visible(top, bottom, 3, 1, 9, 1, 512));
        assertEquals(List.of(1, 0), index.visible(top, bottom, 1, 1, 9, 1, 2));
        assertEquals(4, index.ordinal("below"));
    }

    @Test
    void measuredExtentsKeepTextWithOffscreenAnchorsAndExpireOnFontChange() {
        var index = new MapOverlayIndex(List.of(label("left", 20, 50, 1, 0, 32)), MapOverlayIndex.Entry::label);
        var top = new MapPoint(45, 0);
        var bottom = new MapPoint(100, 100);

        index.measured(0, 5, 1);
        assertEquals(List.of(), index.visible(top, bottom, 1, 1, 9, 1, 10));
        assertEquals(List.of(0), index.visible(top, bottom, 1, 1, 9, 2, 10));

        index.measured(0, 30, 2);
        assertEquals(List.of(0), index.visible(top, bottom, 1, 1, 9, 2, 10));
    }

    @Test
    void hotspotCandidatesRetainSharedEdgesForExactPolygonMatching() {
        var target = new MapHotspotAction.OpenPage("target", new MapPoint(0, 0));
        var hotspots = List.of(
            new MapHotspot("outer", "Outer", square(0, 10), 1, target),
            new MapHotspot("inner", "Inner", square(10, 20), 2, target),
            new MapHotspot("distant", "Distant", square(50, 60), 9, target)
        );
        var index = new MapOverlayIndex(hotspots, MapOverlayIndex.Entry::hotspot);
        var point = new MapPoint(10, 10);
        var matching = index.visible(point, point, 1, 0, 0, 0, 10).stream().map(hotspots::get).toList();

        assertEquals(2, matching.size());
        assertEquals(MapPolygons.hit(hotspots, point), MapPolygons.hit(matching, point));
    }

    @Test
    void regionCandidatesRespectHeightAndPreserveExactFootprintChecks() {
        var below = new MapWorldRegion("below", 0, 0, 0, 20, 5, 20, 5);
        var above = new MapWorldRegion("above", "Above", 0, 10, 0, 20, 15, 20, 10, square(0, 10));
        var regions = List.of(below, above);
        var index = new MapOverlayIndex(regions, MapOverlayIndex.Entry::region);
        var point = new MapPoint(15, 15);

        var matching = index.visible(point, point, 10, 0, 0, 0, 10).stream().map(regions::get).toList();

        assertEquals(List.of(above), matching);
        assertEquals(regions.stream().anyMatch(region -> region.contains(15, 10, 15)),
            matching.stream().anyMatch(region -> region.contains(15, 10, 15)));
    }

    private static MapElement.Label label(String id, int x, int y, int priority, int minimum, int maximum) {
        return new MapElement.Label(id, new MapPoint(x, y), id, -1, new MapLabelStyle("", minimum, maximum, priority));
    }

    private static List<MapPoint> square(int first, int last) {
        return List.of(new MapPoint(first, first), new MapPoint(last, first), new MapPoint(last, last), new MapPoint(first, last));
    }
}
