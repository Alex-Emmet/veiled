package net.methanium.veiled.map.cartography.model;

public sealed interface MapHotspotAction {
    record OpenPage(String pageId, MapPoint focus) implements MapHotspotAction {}
}
