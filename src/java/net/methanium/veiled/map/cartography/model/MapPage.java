package net.methanium.veiled.map.cartography.model;

import java.util.List;

public record MapPage(String id, String displayName, int width, int height, MapProjection projection,
        MapDrawing drawing, List<MapHotspot> hotspots, List<MapWorldRegion> worldRegions) {
    public MapPage {
        hotspots = List.copyOf(hotspots);
        worldRegions = List.copyOf(worldRegions);
    }
}
