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
        var controller = new MapEditorWorldController(null, null, null, null, new FailingReleaseWorldHost(), null, registry);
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
        WorldHost worldHost = new FailingReleaseWorldHost();
        MapEditorWorldController controller = new MapEditorWorldController(
            null, null, null, null, worldHost, null, registry);

        assertFalse(controller.releaseOrDefer(runtime, editor, "Cancelled map edit"));

        assertFalse(registry.snapshot().containsKey(editor));
        assertTrue(controller.hasDeferredCleanup());
    }

    private static final class FailingReleaseWorldHost implements WorldHost {
        @Override public WorldLocation lobby() { throw new UnsupportedOperationException(); }
        @Override public WorldState templateState(MapDefinition map) { throw new UnsupportedOperationException(); }
        @Override public RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId) { throw new UnsupportedOperationException(); }
        @Override public RuntimeMap createEditorWorld(MapDefinition map, UUID editor) { throw new UnsupportedOperationException(); }
        @Override public RuntimeMap createPreviewWorld(MapDefinition map, UUID viewer) { throw new UnsupportedOperationException(); }
        @Override public RuntimeMap createNewEditorWorld(String templateId, UUID editor, double initialRadius) { throw new UnsupportedOperationException(); }
        @Override public RuntimeMap createNewEditorWorldFrom(String templateId, UUID editor, double initialRadius, WorldSource source) { throw new UnsupportedOperationException(); }
        @Override public RuntimeMap createForkEditorWorld(MapDefinition source, String newId, UUID editor) { throw new UnsupportedOperationException(); }
        @Override public RuntimeMap createMigrationWorld(MapDefinition legacyMap, UUID administrator) { throw new UnsupportedOperationException(); }
        @Override public CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
        @Override public PositionRegion finishNewEditorWorld(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
        @Override public CompletableFuture<net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
        @Override public CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime) { throw new UnsupportedOperationException(); }
        @Override public void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition) { throw new UnsupportedOperationException(); }
        @Override public void discardPublishedRevision(MapDefinition definition) { throw new UnsupportedOperationException(); }
        @Override public void release(RuntimeMap runtimeMap) { throw new IllegalStateException("release failed"); }
        @Override public void pruneTemplateHistory(java.util.Collection<MapDefinition> liveDefinitions,
                int retainedUnreferencedRevisions) { throw new UnsupportedOperationException(); }
    }
}
