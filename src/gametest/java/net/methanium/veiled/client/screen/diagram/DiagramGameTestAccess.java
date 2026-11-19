package net.methanium.veiled.client.screen.diagram;

import java.util.List;
import net.minecraft.resources.Identifier;

public final class DiagramGameTestAccess {
    private DiagramGameTestAccess() {}
    public static List<Identifier> cartographerMarkers() {
        return List.of(DiagramMarkerType.CARTOGRAPHER_FIRST.texture(), DiagramMarkerType.CARTOGRAPHER_SECOND.texture(),
            DiagramMarkerType.CARTOGRAPHER_TARGET.texture());
    }
}
