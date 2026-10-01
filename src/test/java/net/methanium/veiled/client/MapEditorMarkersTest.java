package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorView;
import org.junit.jupiter.api.Test;

class MapEditorMarkersTest {
    @Test
    void meetingAreaIsIncludedInTheRenderMarkers() {
        var meeting = new MapEditorRegionView(10, 64, 20, 15, 90, 0);
        var view = new MapEditorView(UUID.randomUUID(), 1, "map", "veiled:editor", null, null,
            List.of(), List.of(), List.of(), meeting, true, true, false);
        var markers = MapEditorMarkers.markers(view);
        assertEquals(1, markers.size());
        assertEquals("meetingArea", markers.getFirst().path());
        assertEquals(EditorMarkerKind.MEETING, markers.getFirst().kind());
        assertEquals(meeting, markers.getFirst().region());
    }
}
