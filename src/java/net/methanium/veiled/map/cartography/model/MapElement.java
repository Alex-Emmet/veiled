package net.methanium.veiled.map.cartography.model;

public sealed interface MapElement {
    String id();
    record Label(String id, MapPoint position, String text, int color, MapLabelStyle style) implements MapElement {
        public Label { if (style == null) style = MapLabelStyle.DEFAULT; }
        public Label(String id, MapPoint position, String text, int color) { this(id, position, text, color, MapLabelStyle.DEFAULT); }
    }
}
