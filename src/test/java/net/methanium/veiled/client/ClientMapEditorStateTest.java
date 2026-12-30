package net.methanium.veiled.client;

import net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.network.view.cartography.CartographyEditorSummary;
import net.methanium.veiled.network.view.cartography.PathSourceRef;
import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;

class ClientMapEditorStateTest {
    @AfterEach
    void clear() {
        ClientMapEditorState.clear();
    }

    @Test
    void ignoresStaleRevisionAndAcceptsANewSession() {
        UUID firstSession = UUID.randomUUID();
        ClientMapEditorState.update(view(firstSession, 5));
        ClientMapEditorState.update(view(firstSession, 4));
        assertEquals(5, ClientMapEditorState.view().revision());

        UUID nextSession = UUID.randomUUID();
        ClientMapEditorState.update(view(nextSession, 0));
        assertEquals(nextSession, ClientMapEditorState.view().sessionId());
    }

    @Test
    void closeOnlyClearsTheMatchingSession() {
        UUID session = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 0));
        ClientMapEditorState.close(UUID.randomUUID());
        assertEquals(session, ClientMapEditorState.view().sessionId());
        ClientMapEditorState.close(session);
        assertNull(ClientMapEditorState.view());
        assertNull(ClientMapEditorState.selectedTarget());
        org.junit.jupiter.api.Assertions.assertFalse(PathEditorTool.enabled());
    }

    @Test
    void aNewSessionClearsSelectionAndPathTool() {
        UUID first = UUID.randomUUID();
        ClientMapEditorState.update(view(first, 0));
        ClientMapEditorState.select(EditorTarget.daySpawn());
        PathEditorTool.setEnabled(true);
        ClientMapEditorState.cartographyPage("bridge");
        ClientMapEditorState.pendingStroke(List.of(new net.methanium.veiled.map.cartography.model.MapPoint(1, 2)));
        ClientMapEditorState.capturedRegion("region", "bridge", 1);

        UUID next = UUID.randomUUID();
        ClientMapEditorState.update(view(next, 0));

        assertNull(ClientMapEditorState.selectedTarget());
        assertNull(ClientMapEditorState.cartographyPage());
        assertNull(ClientMapEditorState.capturedRegionId());
        org.junit.jupiter.api.Assertions.assertTrue(ClientMapEditorState.pendingStroke().isEmpty());
        org.junit.jupiter.api.Assertions.assertFalse(PathEditorTool.enabled());
    }

    @Test
    void aRemovedSelectedSlotLeavesTheIndependentPathToolEnabled() {
        UUID session = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 0));
        ClientMapEditorState.select(new EditorTarget(EditorTargetKind.HOUSE, 1));
        PathEditorTool.setEnabled(true);

        ClientMapEditorState.update(view(session, 1));

        assertNull(ClientMapEditorState.selectedTarget());
        org.junit.jupiter.api.Assertions.assertTrue(PathEditorTool.enabled());
    }

    @Test
    void aPublicationThatOnlyAdvancesThePublishedRevisionReachesTheClient() {
        UUID session = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 1, new PathSourceRef(3, 0, 0, 0, 3, -1)));

        var published = view(session, 2, new PathSourceRef(3, 0, 0, 0, 3, 3));
        ClientMapEditorState.update(published);
        assertEquals(published, ClientMapEditorState.view());

        ClientMapEditorState.update(view(session, 3, new PathSourceRef(3, 1, 0, 0, 3, 3)));
        assertEquals(published, ClientMapEditorState.view());
    }

    private static MapEditorView view(UUID session, long revision, PathSourceRef source) {
        return new MapEditorView(session, revision, revision, "map", "map", "level", null, null, null,
            List.of(), List.of(), List.of(), null, false, false, false, Map.of(), List.of(), false, "",
            CartographyEditorSummary.unavailable(), MapKind.MATCH, SpatialMetadata.EMPTY, null,
            EditorValidationEvidence.EMPTY, null, source);
    }

    private static MapEditorView view(UUID session, long revision) {
        return new MapEditorView(session, revision, "map", "level", null, null,
            List.of(), List.of(), List.of());
    }
}
