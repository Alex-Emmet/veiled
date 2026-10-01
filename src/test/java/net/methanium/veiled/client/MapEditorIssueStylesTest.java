package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.MapEditorIssueView;
import net.methanium.veiled.network.view.MapEditorView;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;

class MapEditorIssueStylesTest {
    @Test
    void warningUsesWarningMarker() {
        assertEquals(EditorMarkerKind.WARNING, MapEditorIssueStyles.kind(
            view(new MapEditorIssueView(IssueSeverity.WARNING, "playerSlots[0].house", "overlap", "geometry",
                new EditorTarget(EditorTargetKind.HOUSE, 0))),
            new EditorTarget(EditorTargetKind.HOUSE, 0), EditorMarkerKind.HOUSE));
    }

    @Test
    void errorTakesPriorityOverWarning() {
        assertEquals(EditorMarkerKind.INVALID, MapEditorIssueStyles.kind(
            view(
                new MapEditorIssueView(IssueSeverity.WARNING, "playerSlots[0].house", "overlap", "geometry",
                    new EditorTarget(EditorTargetKind.HOUSE, 0)),
                new MapEditorIssueView(IssueSeverity.ERROR, "playerSlots[0].house", "outside", "geometry",
                    new EditorTarget(EditorTargetKind.HOUSE, 0))),
            new EditorTarget(EditorTargetKind.HOUSE, 0), EditorMarkerKind.HOUSE));
    }

    private static MapEditorView view(MapEditorIssueView... issues) {
        return new MapEditorView(UUID.randomUUID(), 0, "test", "minecraft:overworld",
            null, null, List.of(), List.of(), List.of(issues));
    }
}
