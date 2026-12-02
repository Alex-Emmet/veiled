package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

enum DiagramMarkerSource {
    PUBLIC_NOMINATION(0),
    ACTIVE_SELECTION(1),
    HOVER_PREVIEW(2),
    PUBLIC_ACTION(3),
    HISTORIC_ACTION(4);

    private final int priority;

    DiagramMarkerSource(int priority) { this.priority = priority; }
    int priority() { return priority; }
}
