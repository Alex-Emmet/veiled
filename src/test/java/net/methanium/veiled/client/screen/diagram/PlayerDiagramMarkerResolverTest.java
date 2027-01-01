package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class PlayerDiagramMarkerResolverTest {
    @Test
    void publicMarkerUsesExplicitSemanticPriority() {
        List<DiagramMarker> markers = PlayerDiagramMarkerResolver.normalize(List.of(
            new DiagramMarker(DiagramMarkerType.PROTECT, DiagramMarkerSource.PUBLIC_ACTION),
            new DiagramMarker(DiagramMarkerType.KILL, DiagramMarkerSource.PUBLIC_ACTION)));

        assertEquals(DiagramMarkerType.KILL, markers.getFirst().type());
    }
}
