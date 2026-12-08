package net.methanium.veiled.map.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.fixtures.MapFixtures;
import org.junit.jupiter.api.Test;

class DetachedEditorCheckpointsTest {
    private static final long INITIAL_BACKOFF = Duration.ofSeconds(1).toNanos();

    @Test
    void normalOperationRetriesTheRetainedCheckpointAtTheBackoffDeadline() throws ReflectiveOperationException {
        checkBackoff(false);
    }

    @Test
    void shutdownRetriesTheRetainedCheckpointAfterItsAttemptBackoff() throws ReflectiveOperationException {
        checkBackoff(true);
    }

    private static void checkBackoff(boolean closing) throws ReflectiveOperationException {
        var fixture = new Fixture();
        fixture.checkpoints.advance();
        if (closing) fixture.checkpoints.beginShutdown();
        assertTrue(fixture.checkpoints.owns(fixture.runtime));
        assertTrue(fixture.workspace.retainedForCheckpoint());
        assertTrue(fixture.checkpoints.diagnostics().anyMatch(line -> line.endsWith("status=IOException")));

        fixture.advance(INITIAL_BACKOFF - 1);
        assertEquals(1, fixture.attempts);
        fixture.advance(INITIAL_BACKOFF);
        assertEquals(2, fixture.attempts);
        assertFalse(fixture.checkpoints.isSettled());

        fixture.settled.complete(null);
        assertTrue(fixture.checkpoints.diagnostics().anyMatch(line -> line.endsWith("status=pending")));
        fixture.checkpoints.release(fixture.workspace);
        assertTrue(fixture.checkpoints.isSettled());
        assertFalse(fixture.workspace.retainedForCheckpoint());
    }

    @Test
    void reattachedEditorPreventsAnAutomaticRetryUntilDeparture() throws ReflectiveOperationException {
        var fixture = new Fixture();
        fixture.checkpoints.advance();
        var editor = fixture.workspace.attach(UUID.randomUUID());

        fixture.advance(INITIAL_BACKOFF);
        assertEquals(1, fixture.attempts);
        fixture.workspace.detach(editor.administrator());
        fixture.checkpoints.advance();
        assertEquals(2, fixture.attempts);
        assertTrue(fixture.checkpoints.owns(fixture.runtime));
    }

    @Test
    void activeSaveAndNonReadyWorkspaceEachBlockTheDueRetry() throws ReflectiveOperationException {
        var fixture = new Fixture();
        fixture.checkpoints.advance();
        fixture.saving = true;
        fixture.advance(INITIAL_BACKOFF);
        assertEquals(1, fixture.attempts);

        fixture.workspace.beginSave();
        fixture.saving = false;
        fixture.checkpoints.advance();
        assertEquals(1, fixture.attempts);
        fixture.workspace.endSave();
        fixture.checkpoints.advance();
        assertEquals(2, fixture.attempts);
    }

    @Test
    void manualRetryBypassesBackoffAndPreservesTheRetainedWorkspace() throws ReflectiveOperationException {
        var fixture = new Fixture();
        fixture.checkpoints.advance();
        fixture.checkpoints.retry();

        assertEquals(2, fixture.attempts);
        assertTrue(fixture.checkpoints.owns(fixture.runtime));
        assertTrue(fixture.workspace.retainedForCheckpoint());
    }

    private static final class Fixture {
        final RuntimeMap runtime;
        final MapEditorWorkspace workspace;
        final DetachedEditorCheckpoints checkpoints;
        final CompletableFuture<Void> settled = new CompletableFuture<>();
        long clock;
        int attempts;
        boolean saving;

        Fixture() throws ReflectiveOperationException {
            var draft = MapDraft.from(MapFixtures.map("village", 1));
            runtime = new RuntimeMap(draft.build(), "village-editor", null, WorldPurpose.EDIT);
            workspace = new MapEditorWorkspace(UUID.randomUUID(), new MapEditorDocument(draft));
            workspace.ready(runtime);
            var recordActor = MapEditorWorkspace.class.getDeclaredMethod("recordActor", MapEditorWorkspace.Actor.class);
            recordActor.setAccessible(true);
            recordActor.invoke(workspace, new MapEditorWorkspace.Actor(UUID.randomUUID(), "Builder"));
            checkpoints = new DetachedEditorCheckpoints(new EditorRuntimeRegistry(), candidate -> candidate == runtime && saving,
                checkpoint -> ++attempts == 1
                    ? CompletableFuture.failedFuture(new IOException("World storage temporarily unavailable")) : settled,
                () -> clock);
            checkpoints.retain(workspace);
        }

        void advance(long now) {
            clock = now;
            checkpoints.advance();
        }
    }
}
