package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapPlayerMarkerTest {
    @Test void headingUsesTheSameAffineProjectionAndPresenceUsesWorldRegions() {
        var page = new MapPage("base", "Base", 64, 64, new MapProjection(0, 0, 20, 20, 0, 0, -1, 1), MapDrawing.empty(), List.of(),
            List.of(new MapWorldRegion("floor", 0, 0, 0, 10, 10, 10, 0)));
        var marker = MapPlayerMarker.of(page, 5, 5, 5, 0);
        assertEquals(MapPlayerMarker.Presence.INSIDE, marker.presence());
        assertEquals(Math.PI, marker.heading(), 1e-8);
        assertEquals(MapPlayerMarker.Presence.OUTSIDE, MapPlayerMarker.of(page, 5, 15, 5, 0).presence());
        assertEquals(MapPlayerMarker.Presence.UNCONFIGURED, MapPlayerMarker.of(CartographyEdits.regions(page, List.of()), 5, 5, 5, 0).presence());
    }
}
