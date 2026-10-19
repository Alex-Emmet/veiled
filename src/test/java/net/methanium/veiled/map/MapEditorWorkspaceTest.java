package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.methanium.veiled.world.WorldPurpose;
import org.junit.jupiter.api.Test;

class MapEditorWorkspaceTest {
    @Test void attachmentsShareHistoryButKeepDistinctTokensAndWorldDirtyState() {
        var document = new MapEditorDocument(new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));
        var workspace = new MapEditorWorkspace(UUID.randomUUID(), document);
        workspace.ready(new RuntimeMap(document.draft().build(), "editor_test", null, WorldPurpose.EDIT));
        var first = workspace.attach(UUID.randomUUID());
        var second = workspace.attach(UUID.randomUUID());
        assertNotEquals(first.sessionId(), second.sessionId());
        first.document().mutate(draft -> draft.setDisplayName("Changed"), "Alice");
        assertSame(first.document(), second.document());
        assertEquals("Changed", second.document().draft().displayName());
        assertEquals("Alice", second.document().undoAuthor());
        assertTrue(second.document().undo());
        assertFalse(workspace.hasUnsavedChanges(0));
        assertTrue(workspace.hasUnsavedChanges(1));
        workspace.markSaved(2, 1);
        assertFalse(workspace.hasUnsavedChanges(1));
        assertFalse(document.canRedo());
        long presentation = document.viewRevision();
        long revision = document.draftRevision();
        workspace.beginSave();
        assertTrue(document.viewRevision() > presentation, "Saving must refresh client presentation");
        assertEquals(revision, document.draftRevision(), "Save status must not change the document revision");
        assertThrows(net.methanium.veiled.server.VeiledOperationException.class, workspace::requireEditable);
        workspace.detach(first.administrator());
        assertEquals(1, workspace.participants().size());
        assertEquals(MapEditorWorkspace.State.SAVING, workspace.state());
        workspace.endSave();
        workspace.requireEditable();
    }
}
