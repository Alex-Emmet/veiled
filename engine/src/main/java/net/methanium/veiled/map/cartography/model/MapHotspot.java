package net.methanium.veiled.map.cartography.model;

import java.util.List;

public record MapHotspot(String id, String label, List<MapPoint> polygon, int priority,
        MapHotspotAction action) {
    public MapHotspot { polygon = List.copyOf(polygon); }
}
