package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class PlayerDiagramMarkerResolverTest {
    @Test
    void historicMarkerUsesExplicitSemanticPriority() {
        List<DiagramMarker> markers = PlayerDiagramMarkerResolver.normalize(List.of(
            new DiagramMarker(DiagramMarkerType.PROTECT, DiagramMarkerSource.HISTORIC_ACTION),
            new DiagramMarker(DiagramMarkerType.KILL, DiagramMarkerSource.HISTORIC_ACTION)));

        assertEquals(DiagramMarkerType.KILL, PlayerDiagramMarkerResolver.primary(markers).type());
    }

    @Test
    void activeSelectionBeatsHistoricSemanticPriority() {
        List<DiagramMarker> markers = PlayerDiagramMarkerResolver.normalize(List.of(
            new DiagramMarker(DiagramMarkerType.KILL, DiagramMarkerSource.HISTORIC_ACTION),
            new DiagramMarker(DiagramMarkerType.PROTECT, DiagramMarkerSource.ACTIVE_SELECTION)));

        assertEquals(DiagramMarkerType.PROTECT, PlayerDiagramMarkerResolver.primary(markers).type());
    }
}
