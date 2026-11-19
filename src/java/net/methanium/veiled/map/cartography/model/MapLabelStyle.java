package net.methanium.veiled.map.cartography.model;

public record MapLabelStyle(String category, double minimumZoom, double maximumZoom, int priority) {
    public static final MapLabelStyle DEFAULT = new MapLabelStyle("", 0, 32, 0);
}
