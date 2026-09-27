package net.methanium.veiled.client.screen;

record DiagramMarker(DiagramMarkerType type, DiagramMarkerSource source) {
    boolean preview() { return source == DiagramMarkerSource.HOVER_PREVIEW; }
}
