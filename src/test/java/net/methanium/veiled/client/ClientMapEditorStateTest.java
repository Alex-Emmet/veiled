package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.view.MapEditorView;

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
    }

    private static MapEditorView view(UUID session, long revision) {
        return new MapEditorView(session, revision, "map", "level", null, null,
            List.of(), List.of(), List.of());
    }
}
