package net.methanium.veiled.client.screen.diagram;

import java.util.List;
import net.minecraft.resources.Identifier;

public final class DiagramGameTestAccess {
    private DiagramGameTestAccess() {}
    public static double[] seatCenter(DiagramViewport viewport, int seatCount, int executionSlots, int seat) {
        var layout = PlayerDiagramLayout.calculate(viewport.left(), viewport.top(), viewport.right(), viewport.bottom(),
            seatCount, executionSlots);
        var point = layout.seats().get(seat);
        return new double[] {point.centerX(), point.centerY()};
    }

    public static List<Identifier> cartographerMarkers() {
        return List.of(DiagramMarkerType.CARTOGRAPHER_FIRST.texture(), DiagramMarkerType.CARTOGRAPHER_SECOND.texture(),
            DiagramMarkerType.CARTOGRAPHER_TARGET.texture());
    }
}
