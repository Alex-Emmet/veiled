package net.methanium.veiled.client.cartography;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import net.methanium.veiled.client.screen.cartography.render.MapLabelLayout;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.model.MapLabelStyle;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec.Overlays;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import org.junit.jupiter.api.Test;

class LiveViewportOverlayTest {
    private static final MapPoint INSIDE = new MapPoint(2, 2);
    private static final List<MapPoint> POLYGON =
        List.of(new MapPoint(0, 0), new MapPoint(8, 0), new MapPoint(8, 8), new MapPoint(0, 8));

    @Test
    void residentCandidatesContinuePastHistoricalCountsAndKeepAuthoredOrder() {
        var viewport = new LiveViewportOverlays();
        var drawn = new AtomicInteger();
        int batch = LiveMapPagesProtocol.MAX_OVERLAYS;
        for (int i = 0; i < 4320; i += batch) {
            var labels = IntStream.range(i, i + batch)
                .<MapElement>mapToObj(index -> label("label_" + index, 0)).toList();
            viewport.accept(new Overlays(i + batch, labels, List.of()), label -> true, hotspot -> {});
        }
        var important = label("important", 10);
        assertTrue(viewport.accept(new Overlays(4321, List.of(important), List.of()), label -> true, hotspot -> {}));
        assertEquals(4096, viewport.labels().size());
        assertEquals("label_4094", viewport.labels().get(4094).id());
        assertEquals(important, viewport.labels().getLast());

        for (int i = 0; i < 1056; i += batch) {
            var links = IntStream.range(i, i + batch).mapToObj(index -> hotspot("link_" + index, 0)).toList();
            viewport.accept(new Overlays(i + batch, List.of(), links), label -> true, hotspot -> drawn.incrementAndGet());
        }
        assertTrue(viewport.omittedHotspots());
        assertEquals("link_1023", viewport.hotspots().getLast().id());
        assertEquals(1056, drawn.get());
    }

    @Test
    void measuredWidthRejectsOffscreenLabelsBeforeRankingVisibleRows() {
        var viewport = new LiveViewportOverlays();
        var left = new MapPoint(32, 0);
        var right = new MapPoint(96, 64);
        int batch = LiveMapPagesProtocol.MAX_OVERLAYS;
        var invisible = new MapElement.Label("offscreen", INSIDE, "A", 0xFF112233, new MapLabelStyle("", 0, 32, 10));
        for (int i = 0; i < 4320; i += batch) {
            var labels = java.util.Collections.<MapElement>nCopies(batch, invisible);
            assertFalse(viewport.accept(new Overlays(i + batch, labels, List.of()),
                label -> MapLabelLayout.visible(label, left, right, 1, 6, 9), hotspot -> {}));
        }

        var overlapping = new MapElement.Label("visible", new MapPoint(29, 2), "B", 0xFF112233, new MapLabelStyle("", 0, 32, 0));
        assertTrue(viewport.accept(new Overlays(-1, List.of(overlapping), List.of()),
            label -> MapLabelLayout.visible(label, left, right, 1, 6, 9), hotspot -> {}));
        assertEquals(List.of(overlapping), viewport.labels());
    }

    @Test
    void exactPointQueryFindsTheBestLinkPastTheResidentOutlineWindow() {
        var links = IntStream.range(0, 1050)
            .mapToObj(index -> hotspot("link_" + index, index == 1049 ? 10 : 0)).toList();
        var page = new MapPage("base", "Base", 64, 64, new MapProjection(0, 0, 0, 0, 1, 1),
            MapDrawing.empty(), links, List.of());
        MapHotspot best = null;
        int offset = 0;
        int windows = 0;
        while (offset != -1) {
            var query = new LiveMapPagesProtocol.HotspotHit(INSIDE, offset);
            var result = LiveMapPagesCodec.readHotspotHit(LiveMapPagesCodec.hotspotHit(page, query), query);
            if (result.hotspot() != null)
                best = best == null ? result.hotspot() : MapPolygons.hit(List.of(best, result.hotspot()), INSIDE);
            offset = result.next();
            assertTrue(++windows <= 10);
        }
        assertEquals(links.getLast(), best);
    }

    private static MapElement.Label label(String id, int priority) {
        return new MapElement.Label(id, INSIDE, id, 0xFF112233, new MapLabelStyle("", 0, 32, priority));
    }

    private static MapHotspot hotspot(String id, int priority) {
        return new MapHotspot(id, id, POLYGON, priority, new MapHotspotAction.OpenPage("base", INSIDE));
    }
}
