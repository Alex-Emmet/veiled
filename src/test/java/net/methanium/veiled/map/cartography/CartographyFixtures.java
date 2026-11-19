package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import java.util.List;

public final class CartographyFixtures {
    private CartographyFixtures() {}
    public static MapPage page(String id) {
        return new MapPage(id, id, 512, 512, new MapProjection(1000, -2000, 256, 256, 2, -3),
            new MapDrawing(PixelLayer.empty().paint(PixelPainting.rectangle(20, 20, 40, 60, 0xFF493426, true), 512, 512), List.of(
                new MapElement.Label("label", new MapPoint(50, 70), "Shared bridge", 0xFF493426))), List.of(), List.of());
    }
    public static CartographyDefinition book() {
        MapPage base = page("base");
        var hotspot = new MapHotspot("stairs", "Upstairs", polygon(), 1,
            new MapHotspotAction.OpenPage("bridge", new MapPoint(100, 80)));
        base = CartographyEdits.hotspots(base, List.of(hotspot));
        MapPage bridge = CartographyEdits.hotspots(page("bridge"), List.of(new MapHotspot("return", "Downstairs", polygon(), 0,
            new MapHotspotAction.OpenPage("base", new MapPoint(20, 20)))));
        return new CartographyDefinition("base", true, CartographyDefinition.PageFallback.LAST_OPENED, List.of(base, bridge));
    }
    public static List<MapPoint> polygon() {
        return List.of(new MapPoint(10, 10), new MapPoint(30, 10), new MapPoint(30, 30), new MapPoint(10, 30));
    }
}
