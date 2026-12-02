package net.methanium.veiled.client.screen.cartography.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.model.MapPoint;
import org.junit.jupiter.api.Test;

class MapHotspotOutlinesTest {
    @Test
    void laterPolygonsReachTheViewportAndOutlinesClipOffscreenSegments() {
        var transform = new MapCanvasTransform(0, 0, 1, 0, 0);
        try (var outlines = new MapHotspotOutlines(transform, new UiRect(0, 0, 40, 20), 32, 24)) {
            var early = List.of(new MapPoint(2, 2), new MapPoint(6, 2), new MapPoint(6, 6));
            for (int i = 0; i < 1056; i++) outlines.add(early);
            outlines.add(List.of(new MapPoint(28, 12), new MapPoint(1_000_000, 12), new MapPoint(28, 18)));

            var covered = new ArrayList<MapPoint>();
            outlines.visitPixels((x, y) -> covered.add(new MapPoint(x, y)));
            assertTrue(covered.contains(new MapPoint(2, 2)));
            assertTrue(covered.contains(new MapPoint(31, 12)));
            assertEquals(32, covered.stream().mapToInt(point -> (int) point.x()).max().orElseThrow() + 1);
        }
    }
}
