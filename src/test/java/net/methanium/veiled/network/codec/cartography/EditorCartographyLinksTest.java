package net.methanium.veiled.network.codec.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction.OpenPage;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Inbound;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Links;
import org.junit.jupiter.api.Test;

class EditorCartographyLinksTest {
    @Test
    void cachedSearchAndInboundReadOnlyVisibleAuthoredOrdinals() {
        var reads = new AtomicInteger();
        var hotspots = new CartographyRows<MapHotspot>(MapHotspot::id) {
            @Override public int size() { return 40; }

            @Override public MapHotspot get(int index) {
                reads.incrementAndGet();
                var triangle = List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(0, 4));
                return new MapHotspot("link_" + index, "Door " + index, triangle, index,
                    new OpenPage(index == 0 ? "base" : "upper", new MapPoint(1, 1)));
            }
        };
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE,
            List.of(page("base", hotspots), page("upper", List.of())));
        var index = new EditorCartographyLinks();
        assertEquals(40, index.links(book, new Links("door", 0, 2)).total());

        reads.set(0);
        var last = index.links(book, new Links("door", 39, 2));
        assertEquals(38, last.offset());
        assertEquals(List.of("link_38", "link_39"), last.rows().stream().map(row -> row.hotspotId()).toList());
        assertEquals(2, reads.get());

        reads.set(0);
        var inbound = index.inbound(book, "upper", new Inbound(38));
        assertEquals(39, inbound.total());
        assertEquals("link_39", inbound.rows().getFirst().hotspot().id());
        assertEquals(1, reads.get());
        assertEquals(0, index.inbound(book, "base", new Inbound(0)).total());
    }

    private static MapPage page(String id, List<MapHotspot> links) {
        return new MapPage(id, id, 64, 64, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(), links, List.of());
    }
}
