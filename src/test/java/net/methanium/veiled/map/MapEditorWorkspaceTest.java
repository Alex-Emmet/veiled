package net.methanium.veiled.map;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.runtime.RuntimeMap;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import org.junit.jupiter.api.Test;

class MapEditorWorkspaceTest {
    private static MapEditorWorkspace readyWorkspace() {
        var document = new MapEditorDocument(new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10)));
        var workspace = new MapEditorWorkspace(UUID.randomUUID(), document);
        workspace.ready(new RuntimeMap(document.draft().build(), "editor_test", null, WorldPurpose.EDIT));
        return workspace;
    }

    @Test void compilationDiagnosticsAreImmutableAndRevisionBoundAcrossAttachments() {
        var workspace = readyWorkspace();
        var document = workspace.document();
        var issues = new java.util.ArrayList<net.methanium.veiled.map.validation.ValidationIssue>();
        issues.add(new net.methanium.veiled.map.validation.ValidationIssue(
            net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.acoustic.malformed_door", "acoustics.portals",
            java.util.List.of("1", "2", "3"), new net.methanium.veiled.map.validation.IssueLocation(1, 2, 3)));
        workspace.recordCompilationIssues(4, 7, new net.methanium.veiled.map.validation.MapCompilationException(issues));
        issues.clear();
        assertEquals(1, workspace.compilationIssues(4, 7).size());
        assertTrue(workspace.compilationIssues(5, 7).isEmpty());
        assertTrue(workspace.compilationIssues(4, 8).isEmpty());
        workspace.attach(UUID.randomUUID());
        assertEquals(1, workspace.compilationIssues(4, 7).size(), "Joining an editor must preserve shared diagnostics");
        workspace.clearCompilationIssues();
        assertTrue(workspace.compilationIssues(4, 7).isEmpty());
    }

    @Test void attachmentsShareHistoryButKeepDistinctTokensAndWorldDirtyState() {
        var workspace = readyWorkspace();
        var document = workspace.document();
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
        assertTrue(document.canRedo());
        long presentation = document.viewRevision();
        long revision = document.draftRevision();
        workspace.beginSave();
        assertTrue(document.viewRevision() > presentation, "Saving must refresh client presentation");
        assertEquals(revision, document.draftRevision(), "Save status must not change the document revision");
        assertThrows(net.methanium.veiled.server.runtime.VeiledOperationException.class, workspace::requireEditable);
        workspace.detach(first.administrator());
        assertEquals(1, workspace.participants().size());
        assertEquals(MapEditorWorkspace.State.SAVING, workspace.state());
        workspace.endSave();
        workspace.requireEditable();
    }

    @Test void adoptingCapturedRevisionDoesNotClearLaterWorldChanges() {
        var workspace = readyWorkspace();
        workspace.beginSave();
        workspace.markSaved(1, 4);
        workspace.endSave();

        assertFalse(workspace.document().dirty());
        assertFalse(workspace.hasUnsavedChanges(4));
        assertTrue(workspace.hasUnsavedChanges(5));
    }
}
