package net.methanium.veiled.client.screen.diagram;

import java.util.List;

final class DiagramCoordinates {
    private DiagramCoordinates() {}

    static DiagramPoint point(DiagramLayout layout, DiagramLocation location) {
        return switch (location) {
            case DiagramLocation.Seat seat -> at(layout.seats(), seat.index());
            case DiagramLocation.Execution slot -> at(layout.executionSlots(), slot.index());
        };
    }

    private static DiagramPoint at(List<DiagramPoint> points, int index) {
        return index >= 0 && index < points.size() ? points.get(index) : null;
    }
}
