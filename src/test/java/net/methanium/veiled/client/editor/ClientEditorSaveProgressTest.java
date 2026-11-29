package net.methanium.veiled.client.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Outcome;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class ClientEditorSaveProgressTest {
    @AfterEach void clear() { ClientMapEditorState.clear(); }

    @Test void stalePacketsAndSnapshotsCannotRegressOrRearmACompletedNotice() {
        UUID session = UUID.randomUUID(), operation = UUID.randomUUID();
        var first = view(session, 0);
        ClientMapEditorState.update(first);
        var completed = progress(operation, 4, Outcome.SUCCEEDED);
        ClientMapEditorState.acceptSaveProgress(session, completed);
        for (long tick = 0; tick < EditorSaveActionBar.TERMINAL_VISIBLE_TICKS; tick++)
            assertNotNull(ClientMapEditorState.nextSaveActionBarText());
        assertNull(ClientMapEditorState.nextSaveActionBarText());

        ClientMapEditorState.acceptSaveProgress(UUID.randomUUID(), progress(operation, 5, Outcome.RUNNING));
        ClientMapEditorState.acceptSaveProgress(session, progress(operation, 3, Outcome.RUNNING));
        ClientMapEditorState.acceptSaveProgress(session, completed);
        ClientMapEditorState.update(withProgress(view(session, 1), progress(operation, 2, Outcome.RUNNING)));
        assertSame(completed, ClientMapEditorState.saveProgress());
        assertNull(ClientMapEditorState.nextSaveActionBarText());

        var next = progress(UUID.randomUUID(), 5, Outcome.RUNNING);
        ClientMapEditorState.acceptSaveProgress(session, next);
        assertSame(next, ClientMapEditorState.saveProgress());
        assertEquals(EditorSavePresentation.text(next), ClientMapEditorState.nextSaveActionBarText());
    }

    @Test void saveAndExitKeepsTheCompletionButNotTheEditorAttachment() {
        UUID session = UUID.randomUUID();
        ClientMapEditorState.update(view(session, 0));
        var completed = progress(UUID.randomUUID(), 2, Outcome.SUCCEEDED);
        ClientMapEditorState.acceptSaveProgress(session, completed);
        ClientMapEditorState.close(UUID.randomUUID());
        assertNotNull(ClientMapEditorState.view());
        ClientMapEditorState.close(session);
        assertNull(ClientMapEditorState.view());
        assertNull(ClientMapEditorState.saveProgress());
        assertEquals(EditorSavePresentation.text(completed), ClientMapEditorState.nextSaveActionBarText());
        ClientMapEditorState.acceptSaveProgress(session, progress(UUID.randomUUID(), 3, Outcome.RUNNING));
        assertEquals(EditorSavePresentation.text(completed), ClientMapEditorState.nextSaveActionBarText());
        ClientMapEditorState.clear();
        assertNull(ClientMapEditorState.nextSaveActionBarText());
    }

    @Test void replacementSessionsAndDisconnectClearOldProgressAndAllowNewSequenceNumbers() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        ClientMapEditorState.update(view(first, 0));
        ClientMapEditorState.acceptSaveProgress(first, progress(UUID.randomUUID(), 8, Outcome.SUCCEEDED));
        ClientMapEditorState.update(view(second, 0));
        assertNull(ClientMapEditorState.saveProgress());
        assertNull(ClientMapEditorState.nextSaveActionBarText());

        var running = progress(UUID.randomUUID(), 1, Outcome.RUNNING);
        ClientMapEditorState.update(withProgress(view(second, 1), running));
        assertSame(running, ClientMapEditorState.saveProgress());
        assertNotNull(ClientMapEditorState.nextSaveActionBarText());
        ClientMapEditorState.clear();
        assertNull(ClientMapEditorState.nextSaveActionBarText());
        ClientMapEditorState.acceptSaveProgress(second, progress(UUID.randomUUID(), 9, Outcome.SUCCEEDED));
        assertNull(ClientMapEditorState.saveProgress());
        assertNull(ClientMapEditorState.nextSaveActionBarText());
    }

    private static EditorSaveProgress progress(UUID operation, long sequence, Outcome outcome) {
        return new EditorSaveProgress(operation, sequence, Purpose.DRAFT, Origin.AUTOMATIC_CHECKPOINT, Phase.COPYING_WORLD,
            outcome, outcome == Outcome.RUNNING ? Finalization.NOT_TERMINAL : Finalization.COMPLETE,
            outcome == Outcome.SUCCEEDED ? 7L : null);
    }

    private static MapEditorView view(UUID session, long revision) {
        return new MapEditorView(session, revision, "map", "level", null, null, List.of(), List.of(), List.of());
    }

    private static MapEditorView withProgress(MapEditorView view, EditorSaveProgress progress) {
        return new MapEditorView(view.sessionId(), view.draftRevision(), view.viewRevision(), view.mapId(), view.displayName(),
            view.levelId(), view.playArea(), view.verticalBounds(), view.daySpawn(), view.slots(), view.executionPositions(),
            view.issues(), view.meetingArea(), view.dirty(), view.canUndo(), view.canRedo(), view.gameDefaults(), view.editorNames(),
            view.saving(), view.undoAuthor(), view.cartography(), view.kind(), view.spatial(), view.panorama(), view.evidence(),
            progress, view.pathSource());
    }
}
