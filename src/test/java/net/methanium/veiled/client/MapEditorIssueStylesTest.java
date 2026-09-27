package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.MapEditorIssueView;
import net.methanium.veiled.network.view.MapEditorView;

class MapEditorIssueStylesTest {
    @Test
    void warningUsesWarningMarker() {
        assertEquals(EditorMarkerKind.WARNING, MapEditorIssueStyles.kind(
            view(new MapEditorIssueView(IssueSeverity.WARNING, "playerSlots[0].house", "overlap")),
            "playerSlots[0].house", EditorMarkerKind.HOUSE));
    }

    @Test
    void errorTakesPriorityOverWarning() {
        assertEquals(EditorMarkerKind.INVALID, MapEditorIssueStyles.kind(
            view(
                new MapEditorIssueView(IssueSeverity.WARNING, "playerSlots[0].house", "overlap"),
                new MapEditorIssueView(IssueSeverity.ERROR, "playerSlots[0].house", "outside")),
            "playerSlots[0].house", EditorMarkerKind.HOUSE));
    }

    private static MapEditorView view(MapEditorIssueView... issues) {
        return new MapEditorView(UUID.randomUUID(), 0, "test", "minecraft:overworld",
            null, null, List.of(), List.of(), List.of(issues));
    }
}
