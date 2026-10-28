package net.methanium.veiled.map.cartography;

public sealed interface MapHotspotAction {
    record OpenPage(String pageId, MapPoint focus) implements MapHotspotAction {}
}
