package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MapEditorSessionTest {
    @Test void historyEvictionKeepsUndoRedoAndAuthorsTogether() {
        var document = new MapEditorDocument(new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)), 0, false, 5000);
        document.mutate(draft -> draft.setDisplayName("One"), "Alice");
        document.mutate(draft -> draft.setDisplayName("Two"), "Bob");
        document.mutate(draft -> draft.setDisplayName("Three"), "Carol");
        assertTrue(document.historyBytes() <= 5000);
        assertEquals("Carol", document.undoAuthor());
        assertTrue(document.undo()); assertEquals("Two", document.draft().displayName());
        assertEquals("Bob", document.undoAuthor());
        assertTrue(document.redo()); assertEquals("Three", document.draft().displayName());
        assertTrue(document.undo()); assertTrue(document.undo());
        assertEquals("One", document.draft().displayName());
        assertFalse(document.undo());
        document.markSaved(1); assertEquals(0, document.historyBytes());
    }
    @Test
    void mutationUndoAndRedoAdvanceDraftAndViewRevisions() {
        MapEditorDocument session = new MapEditorDocument(
            new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));

        assertEquals(0L, session.draftRevision());
        assertEquals(0L, session.viewRevision());
        assertFalse(session.canUndo());
        assertFalse(session.undo());
        assertEquals(0L, session.draftRevision());
        assertEquals(0L, session.viewRevision());

        session.mutate(draft -> draft.setDisplayName("Changed"));
        assertEquals(1L, session.draftRevision());
        assertEquals(1L, session.viewRevision());
        assertTrue(session.canUndo());
        assertTrue(session.undo());
        assertEquals(2L, session.draftRevision());
        assertEquals(2L, session.viewRevision());
        assertFalse(session.canUndo());
        assertTrue(session.canRedo());
        assertTrue(session.redo());
        assertEquals(3L, session.draftRevision());
        assertEquals(3L, session.viewRevision());
        assertTrue(session.canUndo());
        assertFalse(session.canRedo());
        assertEquals("Changed", session.draft().displayName());
    }

    @Test
    void undoToInitialStateClearsDirty() {
        MapEditorDocument session = new MapEditorDocument(
            new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));

        session.mutate(draft -> draft.setDisplayName("Changed"));
        assertTrue(session.dirty());

        session.undo();

        assertFalse(session.dirty());
    }

    @Test
    void noOpMutationDoesNotCreateHistory() {
        MapEditorDocument session = new MapEditorDocument(
            new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));
        String current = session.draft().displayName();

        assertFalse(session.mutate(draft -> draft.setDisplayName(current)));
        assertFalse(session.canUndo());
        assertEquals(0L, session.draftRevision());
    }

    @Test
    void presentationRefreshDoesNotChangeDraftRevisionAndSaveCreatesCheckpoint() {
        MapEditorDocument session = new MapEditorDocument(
            new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));
        session.mutate(draft -> draft.setDisplayName("Changed"));
        long draftRevision = session.draftRevision();
        long viewRevision = session.viewRevision();

        session.refreshPresentation();
        assertEquals(draftRevision, session.draftRevision());
        assertEquals(viewRevision + 1, session.viewRevision());
        session.markSaved(1);

        assertFalse(session.dirty());
        assertFalse(session.canUndo());
        assertFalse(session.canRedo());
        assertEquals(1, session.baseMapRevision());
        assertTrue(session.persisted());
    }
}
