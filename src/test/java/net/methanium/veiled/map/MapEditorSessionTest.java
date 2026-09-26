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
        assertTrue(session.canRedo());
        assertTrue(session.redo());
        assertEquals(3L, session.editorRevision());
        assertEquals("Changed", session.draft().displayName());
    }
}
