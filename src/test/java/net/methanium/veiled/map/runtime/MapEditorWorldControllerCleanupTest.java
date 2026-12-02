package net.methanium.veiled.map.runtime;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.runtime.RuntimeMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;

class MapEditorWorldControllerCleanupTest {
    @Test void leavingOneOfTwoEditorsDoesNotReleaseTheirSharedRuntime() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var runtime = new RuntimeMap(null, "shared", null, WorldPurpose.EDIT);
        var registry = new EditorRuntimeRegistry();
        registry.bind(first, runtime);
        registry.markWorldChanged(first);
        registry.bind(second, runtime);
        org.junit.jupiter.api.Assertions.assertEquals(1L, registry.worldRevision(second));
        var controller = new MapEditorWorldController(null, null, null, null, failingReleaseWorlds(), null, registry);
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
        var worldHost = failingReleaseWorlds();
        MapEditorWorldController controller = new MapEditorWorldController(
            null, null, null, null, worldHost, null, registry);

        assertFalse(controller.releaseOrDefer(runtime, editor, "Cancelled map edit"));

        assertFalse(registry.snapshot().containsKey(editor));
        assertTrue(controller.hasDeferredCleanup());
    }

    private static net.methanium.veiled.infrastructure.world.api.EditorWorlds failingReleaseWorlds() {
        return new net.methanium.veiled.infrastructure.world.api.EditorWorlds() {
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
                    java.util.concurrent.Callable<T> operation) { throw new UnsupportedOperationException(); }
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
