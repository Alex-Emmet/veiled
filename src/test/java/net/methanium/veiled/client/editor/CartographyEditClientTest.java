package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CartographyEditClientTest {
    @AfterEach void clear() { ClientMapEditorState.clear(); CartographyEditClient.pending(); }

    private MapEditorView view(UUID session, long revision, boolean configured) {
        return new MapEditorView(session, revision, revision, "map", "Map", "level", null, null, null,
            List.of(), List.of(), List.of(), null, true, false, false, Map.of(), List.of(), false, "",
            new CartographyEditorSummary(configured, "base", List.of(), revision), net.methanium.veiled.map.model.MapKind.MATCH,
            net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY, null,
            net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence.EMPTY, null,
            net.methanium.veiled.network.view.cartography.PathSourceRef.EMPTY);
    }

    @Test void missingAcknowledgementTriggersRecoveryWithoutClearingPending() {
        var session = UUID.randomUUID(); var id = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 1, false));
        CartographyEditClient.track(session, 1, id, new MapEditorAction.CreateMap(), 100);
        assertFalse(CartographyEditClient.recoveryDue(1000));
        assertTrue(CartographyEditClient.recoveryDue(20_000_000_100L));
        assertTrue(CartographyEditClient.pending());
        assertFalse(CartographyEditClient.recoveryDue(20_000_000_101L));
        CartographyEditClient.acknowledge(new CartographyEditorAckPayload(session, UUID.randomUUID(), 1, 2, true));
        ClientMapEditorState.update(view(session, 2, false));
        assertTrue(CartographyEditClient.pending());
        CartographyEditClient.acknowledge(new CartographyEditorAckPayload(session, id, 1, 2, true));
        assertFalse(CartographyEditClient.pending());
    }

    @Test void acceptedOperationStillWaitsForDelayedAuthoritativeDocument() {
        var session = UUID.randomUUID(); var id = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 1, true));
        CartographyEditClient.track(session, 1, id, new MapEditorAction.RenamePage("base", "Name"), 0);
        CartographyEditClient.acknowledge(new CartographyEditorAckPayload(session, id, 1, 2, true));
        ClientMapEditorState.update(view(session, 2, true));
        assertTrue(CartographyEditClient.pending());
        assertTrue(CartographyEditClient.recoveryDue(20_000_000_000L));
        assertTrue(CartographyEditClient.pending());
        ClientMapEditorState.update(view(UUID.randomUUID(), 0, false));
        assertFalse(CartographyEditClient.pending());
    }

    @Test void explicitRejectionClearsPending() {
        var session = UUID.randomUUID(); var id = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 1, true));
        CartographyEditClient.track(session, 1, id, new MapEditorAction.CreateMap(), 0);
        CartographyEditClient.acknowledge(new CartographyEditorAckPayload(session, id, 1, 1, false));
        assertFalse(CartographyEditClient.pending());
    }

    @Test void trackedSubmissionWaitsForAcknowledgementAndAuthoritativeRevision() {
        var session = UUID.randomUUID(); var id = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 1, false));
        var ticket = new CartographyEditClient.SubmissionTicket(session, id, 1);
        CartographyEditClient.track(session, 1, id, new MapEditorAction.CreateMap(), 0);

        assertEquals(CartographyEditClient.SubmissionStatus.PENDING, CartographyEditClient.status(ticket));
        CartographyEditClient.acknowledge(new CartographyEditorAckPayload(session, id, 1, 2, true));
        assertEquals(CartographyEditClient.SubmissionStatus.PENDING, CartographyEditClient.status(ticket));

        ClientMapEditorState.update(view(session, 2, false));
        assertEquals(CartographyEditClient.SubmissionStatus.ACCEPTED, CartographyEditClient.status(ticket));
    }
}
