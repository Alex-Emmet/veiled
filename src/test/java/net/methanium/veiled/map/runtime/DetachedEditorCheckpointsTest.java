package net.methanium.veiled.map.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.fixtures.MapFixtures;
import org.junit.jupiter.api.Test;

class DetachedEditorCheckpointsTest {
    @Test
    void shutdownRetriesTheRetainedCheckpointAfterItsAttemptBackoff() throws ReflectiveOperationException {
        var clock = new AtomicLong();
        var attempts = new AtomicInteger();
        var settled = new CompletableFuture<Void>();
        var draft = MapDraft.from(MapFixtures.map("village", 1));
        var runtime = new RuntimeMap(draft.build(), "village-editor", null, WorldPurpose.EDIT);
        var workspace = new MapEditorWorkspace(UUID.randomUUID(), new MapEditorDocument(draft));
        workspace.ready(runtime);
        var recordActor = MapEditorWorkspace.class.getDeclaredMethod("recordActor", MapEditorWorkspace.Actor.class);
        recordActor.setAccessible(true);
        recordActor.invoke(workspace, new MapEditorWorkspace.Actor(UUID.randomUUID(), "Builder"));
        var checkpoints = new DetachedEditorCheckpoints(new EditorRuntimeRegistry(), candidate -> false,
            checkpoint -> attempts.incrementAndGet() == 1
                ? CompletableFuture.failedFuture(new IOException("World storage temporarily unavailable")) : settled,
            clock::get);
        checkpoints.retain(workspace);

        checkpoints.advance();
        checkpoints.beginShutdown();
        checkpoints.advance();
        assertEquals(1, attempts.get());
        assertTrue(checkpoints.owns(runtime));
        assertTrue(workspace.retainedForCheckpoint());

        clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
        checkpoints.advance();
        assertEquals(2, attempts.get());
        assertFalse(checkpoints.isSettled());

        settled.complete(null);
        checkpoints.release(workspace);
        assertTrue(checkpoints.isSettled());
        assertFalse(workspace.retainedForCheckpoint());
    }
}
