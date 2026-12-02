package net.methanium.veiled.map.cartography.model;

import java.util.List;

public record MapPage(String id, String displayName, int width, int height, MapProjection projection,
        MapDrawing drawing, List<MapHotspot> hotspots, List<MapWorldRegion> worldRegions) {
    public MapPage {
        hotspots = CartographyRows.freeze(hotspots, MapHotspot::id);
        worldRegions = CartographyRows.freeze(worldRegions, MapWorldRegion::id);
    }
}
