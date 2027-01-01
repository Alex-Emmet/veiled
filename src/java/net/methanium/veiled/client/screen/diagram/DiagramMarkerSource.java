package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

enum DiagramMarkerSource {
    PUBLIC_NOMINATION(0),
    PUBLIC_ACTION(1);

    private final int priority;

    DiagramMarkerSource(int priority) { this.priority = priority; }
    int priority() { return priority; }
}
