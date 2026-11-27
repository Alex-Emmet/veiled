package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.authoring.HistorySizes;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapDraftState;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.methanium.veiled.map.cartography.CartographyFixtures;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import org.junit.jupiter.api.Test;

class MapEditorSessionTest {
    @Test
    void failedMutationDoesNotChangeDocumentOrHistory() {
        var document = new MapEditorDocument(
            new MapDraft("test", "Original", "test", new CircularPlayArea(0, 0, 10))
        );
        document.mutate(draft -> draft.setDisplayName("Saved in undo"), "Alice");
        document.mutate(draft -> draft.setDisplayName("Second change"), "Bob");
        document.undo();

        MapDraftState before = document.draft().snapshot();
        long draftRevision = document.draftRevision();
        long viewRevision = document.viewRevision();
        long cartographyRevision = document.cartographyRevision();
        long historyBytes = document.historyBytes();

        assertThrows(IllegalArgumentException.class, () -> document.mutate(draft -> {
            draft.setDisplayName("Modified");
            draft.addPlayerSlot();
            throw new IllegalArgumentException("Failure");
        }, "Bob"));

        assertEquals(before, document.draft().snapshot());
        assertEquals(draftRevision, document.draftRevision());
        assertEquals(viewRevision, document.viewRevision());
        assertEquals(cartographyRevision, document.cartographyRevision());
        assertEquals(historyBytes, document.historyBytes());
        assertTrue(document.dirty());
        assertEquals("Alice", document.undoAuthor());
        assertTrue(document.canRedo());
        assertTrue(document.redo());
        assertEquals("Second change", document.draft().displayName());
        assertEquals("Bob", document.undoAuthor());
    }

    @Test
    void historyBudgetMayEvictEveryEntryWithoutRejectingMutation() {
        var document = new MapEditorDocument(
            new MapDraft("test", "Original", "test", new CircularPlayArea(0, 0, 10)),
            0,
            false,
            0
        );

        assertTrue(document.mutate(draft -> draft.setDisplayName("Changed")));

        assertEquals("Changed", document.draft().displayName());
        assertEquals(0, document.historyBytes());
        assertFalse(document.canUndo());
        assertTrue(document.dirty());
    }

    @Test
    void cartographyHistorySharesBudgetAndPreservesUnrelatedChanges() {
        var document = new MapEditorDocument(
            new MapDraft("test", "Original", "test", new CircularPlayArea(0, 0, 10)),
            0,
            false,
            1_000_000
        );

        document.mutate(draft -> draft.setCartography(CartographyFixtures.book()));
        long cartographyHistoryBytes = document.historyBytes();
        assertTrue(cartographyHistoryBytes > 0);
        assertTrue(document.canUndoCartography());

        document.mutate(draft -> draft.setDisplayName("Renamed"));
        assertTrue(document.historyBytes() > cartographyHistoryBytes);
        assertTrue(document.undoCartography());
        assertEquals("Renamed", document.draft().displayName());
        assertNull(document.draft().cartography());
        assertTrue(document.historyBytes() <= 1_000_000);
    }

    @Test
    void historyBudgetEvictsOldestCartographyEntryBeforeNewerGeneralEntry() {
        MapDraft draft = new MapDraft(
            "test",
            "Original",
            "test",
            new CircularPlayArea(0, 0, 10)
        );
        draft.setCartography(CartographyFixtures.book());
        long budget = HistorySizes.fullState(draft.snapshot());
        var document = new MapEditorDocument(draft, 0, false, budget);

        assertTrue(document.mutate(
            value -> value.setCartography(null)
        ));

        assertTrue(document.canUndo());
        assertFalse(document.canUndoCartography());
        assertTrue(document.historyBytes() <= budget);
    }

    @Test
    void generalUndoInvalidatesIndependentCartographyHistoryAndSaveRetainsIt() {
        var document = new MapEditorDocument(
            new MapDraft("test", "Original", "test", new CircularPlayArea(0, 0, 10))
        );

        document.mutate(draft -> draft.setCartography(CartographyFixtures.book()));
        assertTrue(document.canUndoCartography());
        assertTrue(document.undo());
        assertFalse(document.canUndoCartography());
        assertFalse(document.canRedoCartography());

        document.redo();
        document.mutate(draft -> draft.setCartography(null));
        assertTrue(document.canUndoCartography());
        long historyBytes = document.historyBytes();
        document.markSaved(1);
        assertEquals(historyBytes, document.historyBytes());
        assertTrue(document.undoCartography());
        assertTrue(document.dirty());
        assertTrue(document.redoCartography());
        assertFalse(document.dirty());

        document.discardHistory();
        assertEquals(0, document.historyBytes());
    }

    @Test
    void historyLeasesSharePagesAndReleaseThemAfterTheLastReference() {
        var book = CartographyFixtures.book();
        var next = CartographyEdits.replacePage(book, CartographyEdits.rename(book.page("base"), "New name"));
        var history = new HistorySizes.CartographyHistory();
        var general = history.retain(book);
        var cartography = history.retain(book);
        var later = history.retain(next);

        assertTrue(history.bytes() < HistorySizes.cartography(book) + HistorySizes.cartography(next));
        general.close();
        assertSame(book, cartography.definition());
        cartography.close();

        assertEquals(HistorySizes.cartography(next), history.bytes());
        assertSame(next, later.definition());
        later.close();
        assertEquals(0, history.bytes());
    }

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
        document.markSaved(1);
        assertTrue(document.canRedo());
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
        MapEditorDocument session = changedDocument();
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
        MapEditorDocument session = changedDocument();
        long draftRevision = session.draftRevision();
        long viewRevision = session.viewRevision();

        session.refreshPresentation();
        assertEquals(draftRevision, session.draftRevision());
        assertEquals(viewRevision + 1, session.viewRevision());
        session.markSaved(1);

        assertFalse(session.dirty());
        assertEquals(1, session.baseMapRevision());
        assertTrue(session.persisted());
        assertTrue(session.undo());
        assertTrue(session.dirty());
        assertTrue(session.redo());
        assertFalse(session.dirty());
    }

    @Test
    void acknowledgementUsesCapturedStateAsTheSavedBaseline() {
        var document = changedDocument();
        var saved = document.snapshot();
        document.mutate(draft -> draft.setDisplayName("Later edit"));

        document.markSaved(1, saved);

        assertEquals("Later edit", document.draft().displayName());
        assertTrue(document.dirty());
        assertTrue(document.undo());
        assertEquals(saved, document.snapshot());
        assertFalse(document.dirty());
        assertTrue(document.redo());
        assertTrue(document.dirty());
    }
    private static MapEditorDocument changedDocument() {
        var session = new MapEditorDocument(new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));
        session.mutate(draft -> draft.setDisplayName("Changed"));
        return session;
    }

}
