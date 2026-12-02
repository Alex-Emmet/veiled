package net.methanium.veiled.client;

import net.methanium.veiled.client.editor.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;

class MapEditorIssueStylesTest {
    @Test
    void warningUsesWarningMarker() {
        assertEquals(EditorMarkerKind.WARNING, MapEditorIssueStyles.kind(
            view(new MapEditorIssueView(IssueSeverity.WARNING, "map.position.meeting_seat_overlap", "playerSlots[0].house", List.of("1", "2"), "geometry",
                new EditorTarget(EditorTargetKind.HOUSE, 0))),
            new EditorTarget(EditorTargetKind.HOUSE, 0), EditorMarkerKind.HOUSE));
    }

    @Test
    void errorTakesPriorityOverWarning() {
        assertEquals(EditorMarkerKind.INVALID, MapEditorIssueStyles.kind(
            view(
                new MapEditorIssueView(IssueSeverity.WARNING, "map.position.meeting_seat_overlap", "playerSlots[0].house", List.of("1", "2"), "geometry",
                    new EditorTarget(EditorTargetKind.HOUSE, 0)),
                new MapEditorIssueView(IssueSeverity.ERROR, "map.position.outside_play_area", "playerSlots[0].house", List.of(), "geometry",
                    new EditorTarget(EditorTargetKind.HOUSE, 0))),
            new EditorTarget(EditorTargetKind.HOUSE, 0), EditorMarkerKind.HOUSE));
    }

    private static MapEditorView view(MapEditorIssueView... issues) {
        return new MapEditorView(UUID.randomUUID(), 0, "test", "minecraft:overworld",
            null, null, List.of(), List.of(), List.of(issues));
    }
}
