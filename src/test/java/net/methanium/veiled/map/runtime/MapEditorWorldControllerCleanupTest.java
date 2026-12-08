package net.methanium.veiled.map.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.api.EditorWorlds;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Cell;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Manifest;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapEditorWorldControllerCleanupTest {
    @TempDir Path staging;

    @Test void leavingOneOfTwoEditorsDoesNotReleaseTheirSharedRuntime() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var runtime = new RuntimeMap(null, "shared", null, WorldPurpose.EDIT);
        var registry = new EditorRuntimeRegistry();
        registry.bind(first, runtime);
        registry.markWorldChanged(first);
        registry.bind(second, runtime);
        org.junit.jupiter.api.Assertions.assertEquals(1L, registry.worldRevision(second));
        var controller = new MapEditorWorldController(null, null, null, null, failingReleaseWorlds(null), null, registry);
        assertTrue(controller.releaseOrDefer(runtime, first, "Leave shared map"));
        assertFalse(controller.hasDeferredCleanup());
        assertTrue(registry.get(second) == runtime);
        assertFalse(controller.releaseOrDefer(runtime, second, "Final departure"));
        assertTrue(controller.hasDeferredCleanup());
    }

    @Test
    void failedRuntimeReleaseRemovesActiveRegistrationAndDefersCleanup() {
        UUID editor = UUID.randomUUID();
        RuntimeMap runtime = new RuntimeMap(null, "runtime-test", null, WorldPurpose.EDIT);
        EditorRuntimeRegistry registry = new EditorRuntimeRegistry();
        registry.bind(editor, runtime);
        var worldHost = failingReleaseWorlds(null);
        MapEditorWorldController controller = new MapEditorWorldController(
            null, null, null, null, worldHost, null, registry);

        assertFalse(controller.releaseOrDefer(runtime, editor, "Cancelled map edit"));

        assertFalse(registry.snapshot().containsKey(editor));
        assertTrue(controller.hasDeferredCleanup());
    }

    @Test
    void callerCancellationDoesNotPermitEarlyPathPreviewDeletion() throws Exception {
        checkAdmittedPreviewRead(true);
    }

    @Test
    void aRejectedReadDoesNotBypassTheAdmittedReadOrBlockDeletionAfterItFails() throws Exception {
        checkAdmittedPreviewRead(false);
    }

    private void checkAdmittedPreviewRead(boolean cancel) throws Exception {
        var preview = newPreview();
        var malformedCell = Files.write(previewDirectory().resolve("1_0_0"), new byte[] {1});
        var cleanup = new EditorRuntimeCleanup(null, null, null, null);
        var ownerTasks = new ConcurrentLinkedQueue<Runnable>();
        var drain = new AtomicReference<DetachedStorageDrain>();
        var workerUnblocked = new CompletableFuture<Void>();
        try (var worker = new WorldIoExecutor("Path-preview fixture", 1)) {
            worker.submit(workerUnblocked::join);
            var document = new MapEditorDocument(MapDraft.from(MapFixtures.map("preview", 1)));
            var workspace = new MapEditorWorkspace(UUID.randomUUID(), document);
            var capture = new EditorCaptureIdentity(workspace.id(), "preview", 0, 0, 0, 0, 0);
            workspace.installPathPreview(capture, -1, preview, failingReleaseWorlds(worker), ownerTasks::add,
                (store, readers) -> drain.set(cleanup.retirePathPreview(store, readers)));

            try {
                var accepted = workspace.readPathPreview(preview, new Cell(1, 0, 0), 0);
                var rejected = workspace.readPathPreview(preview, new Cell(2, 0, 0), 0);
                if (cancel) assertTrue(accepted.cancel(false));
                assertInstanceOf(RejectedExecutionException.class,
                    assertThrows(ExecutionException.class, () -> rejected.get(5, TimeUnit.SECONDS)).getCause());

                workspace.clearPathPreview();
                workspace.clearPathPreview();
                assertThrows(IllegalStateException.class, () -> workspace.readPathPreview(preview, new Cell(0, 0, 0), 0));
                assertSame(drain.get(), cleanup.retirePathPreview(preview, CompletableFuture.completedFuture(null)));
                assertEquals("Waiting for dependent work", drain.get().current().diagnostics());
                assertFalse(cleanup.drainPathPreviewRetirements(new ShutdownDeadline(0, () -> 0)));
                assertTrue(Files.exists(malformedCell));

                workerUnblocked.complete(null);
                if (!cancel) {
                    assertInstanceOf(IOException.class,
                        assertThrows(ExecutionException.class, () -> accepted.get(5, TimeUnit.SECONDS)).getCause());
                }
                drain.get().settled().get(5, TimeUnit.SECONDS);
                cleanup.advancePathPreviewRetirements();
                assertTrue(cleanup.pathPreviewRetirements().findAny().isEmpty());
                assertFalse(Files.exists(malformedCell.getParent()));
            } finally {
                workerUnblocked.complete(null);
            }
        }
    }

    @Test
    void pathPreviewCleanupRetriesPartialDeletionAndKeepsTheReceiptUntilSuccess() throws Exception {
        var preview = newPreview();
        var directory = previewDirectory();
        var removed = Files.createFile(directory.resolve("removed"));
        var retained = Files.createFile(directory.resolve("retained"));
        var attempts = new AtomicInteger();
        var retryAllowed = new CompletableFuture<Void>();
        var cleanup = new EditorRuntimeCleanup(null, null, null, null, store -> {
            if (attempts.incrementAndGet() == 1) {
                Files.delete(removed);
                throw new IOException("Injected partial path preview deletion");
            }
            retryAllowed.join();
            store.close();
        });
        var drain = cleanup.retirePathPreview(preview, CompletableFuture.completedFuture(null));
        try {
            assertInstanceOf(IOException.class,
                assertThrows(ExecutionException.class, () -> drain.firstAttempt().get(5, TimeUnit.SECONDS)).getCause());
            cleanup.advancePathPreviewRetirements();
            assertEquals(DrainOutcome.State.RETAINED_PENDING, cleanup.pathPreviewRetirements().findFirst().orElseThrow().state());
            assertFalse(Files.exists(removed));
            assertTrue(Files.exists(retained));
        } finally {
            retryAllowed.complete(null);
        }
        drain.settled().get(5, TimeUnit.SECONDS);
        assertEquals(2, attempts.get());
        assertFalse(Files.exists(directory));
        assertTrue(cleanup.drainPathPreviewRetirements(new ShutdownDeadline(0, () -> 0)));
    }

    @Test
    void exceptionalPathPreviewDependencyStaysVisibleAfterShutdownDeadline() throws Exception {
        var preview = newPreview();
        var directory = previewDirectory();
        var cleanup = new EditorRuntimeCleanup(null, null, null, null);
        var failure = new IOException("Reader ownership is uncertain");
        var drain = cleanup.retirePathPreview(preview, CompletableFuture.failedFuture(failure));

        assertFalse(cleanup.drainPathPreviewRetirements(new ShutdownDeadline(0, () -> 0)));
        var recorded = cleanup.pathPreviewRetirements().findFirst().orElseThrow();
        assertEquals(DrainOutcome.State.FAILED, recorded.state());
        assertTrue(recorded.diagnostics().contains(failure.getMessage()));
        assertSame(drain, cleanup.retirePathPreview(preview, CompletableFuture.completedFuture(null)));
        assertTrue(Files.exists(directory));
    }

    private PathPreviewStore newPreview() throws ReflectiveOperationException {
        var constructor = PathPreviewStore.class.getDeclaredConstructor(Path.class, Manifest.class);
        constructor.setAccessible(true);
        return constructor.newInstance(staging, new Manifest(UUID.randomUUID(), "0".repeat(64), "1".repeat(64)));
    }

    private Path previewDirectory() throws IOException {
        try (var paths = Files.list(staging)) {
            return paths.findFirst().orElseThrow();
        }
    }

    private static EditorWorlds failingReleaseWorlds(WorldIoExecutor worker) {
        return new EditorWorlds() {
            @Override public net.methanium.veiled.infrastructure.world.api.RuntimeCreation openEditorWorld(MapDefinition map, UUID editor,
                    net.methanium.veiled.infrastructure.world.PublishedMatchSource source) { throw new UnsupportedOperationException(); }
            @Override public net.methanium.veiled.infrastructure.world.api.RuntimeCreation openNewEditorWorld(String id, UUID editor,
                    double radius, WorldSource source) { throw new UnsupportedOperationException(); }
            @Override public net.methanium.veiled.infrastructure.world.api.RuntimeCreation openForkEditorWorld(MapDefinition map,
                    String id, UUID editor, net.methanium.veiled.infrastructure.world.PublishedMatchSource source) { throw new UnsupportedOperationException(); }
            @Override public net.methanium.veiled.infrastructure.world.api.RuntimeCreation openMigrationWorld(MapDefinition map, UUID editor) {
                throw new UnsupportedOperationException();
            }
            @Override public WorldState templateState(MapDefinition map) { throw new UnsupportedOperationException(); }
            @Override public WorldState templateState(MapDefinition map, WorldPurpose purpose) { throw new UnsupportedOperationException(); }
            @Override public CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor) { throw new UnsupportedOperationException(); }
            @Override public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String id, UUID editor, double radius) { throw new UnsupportedOperationException(); }
            @Override public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String id, UUID editor, double radius, WorldSource source) { throw new UnsupportedOperationException(); }
            @Override public CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition map, String id, UUID editor) { throw new UnsupportedOperationException(); }
            @Override public CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition map, UUID editor) { throw new UnsupportedOperationException(); }
            @Override public CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
            @Override public PositionRegion finishNewEditorWorld(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
            @Override public WorldLocation recoveryLocation() { throw new UnsupportedOperationException(); }
            @Override public void leaveScene(net.minecraft.server.level.ServerPlayer player) { throw new UnsupportedOperationException(); }
            @Override public void enterLobby(net.minecraft.server.level.ServerPlayer player) { throw new UnsupportedOperationException(); }
            @Override public void releasePreparation(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
            @Override public void release(RuntimeMap runtime) { throw new IllegalStateException("release failed"); }
            @Override public <T> CompletableFuture<T> submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage stage,
                    java.util.concurrent.Callable<T> operation) {
                var submitted = worker.submit(operation);
                return submitted.workerFinished().thenCompose(ignored -> submitted.completion());
            }
            @Override public CompletableFuture<net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult> compileEditorAcoustics(
                    RuntimeMap runtime, MapDefinition definition, net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey key) { throw new UnsupportedOperationException(); }
            @Override public java.util.Optional<net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress> editorAcousticProgress(
                    net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey key) { throw new UnsupportedOperationException(); }
            @Override public net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts preparationTimeouts() { throw new UnsupportedOperationException(); }
            @Override public boolean hasCompiledAcoustics(MapDefinition map) { throw new UnsupportedOperationException(); }
            @Override public void invalidateEditorAcoustics(String runtimeId) { throw new UnsupportedOperationException(); }
            @Override public void cancelPreparation(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
        };
    }
}
