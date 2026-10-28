package net.methanium.veiled.map.cartography;

public sealed interface MapElement {
    String id();
    record Label(String id, MapPoint position, String text, int color) implements MapElement {}
}
