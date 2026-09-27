package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class MapEditorSessionTest {
    @Test
    void mutationUndoAndRedoAdvanceEditorRevision() {
        MapEditorSession session = new MapEditorSession(UUID.randomUUID(),
            new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));

        assertEquals(0L, session.editorRevision());
        assertFalse(session.canUndo());
        assertFalse(session.undo());
        assertEquals(0L, session.editorRevision());

        session.mutate(draft -> draft.setDisplayName("Changed"));
        assertEquals(1L, session.editorRevision());
        assertTrue(session.canUndo());
        assertTrue(session.undo());
        assertEquals(2L, session.editorRevision());
        assertFalse(session.canUndo());
        assertTrue(session.canRedo());
        assertTrue(session.redo());
        assertEquals(3L, session.editorRevision());
        assertTrue(session.canUndo());
        assertFalse(session.canRedo());
        assertEquals("Changed", session.draft().displayName());
    }

    @Test
    void undoToInitialStateClearsDirty() {
        MapEditorSession session = new MapEditorSession(UUID.randomUUID(),
            new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));

        session.mutate(draft -> draft.setDisplayName("Changed"));
        assertTrue(session.dirty());

        session.undo();

        assertFalse(session.dirty());
    }

    @Test
    void noOpMutationDoesNotCreateHistory() {
        MapEditorSession session = new MapEditorSession(UUID.randomUUID(),
            new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));
        String current = session.draft().displayName();

        assertFalse(session.mutate(draft -> draft.setDisplayName(current)));
        assertFalse(session.canUndo());
        assertEquals(0L, session.editorRevision());
    }
}
