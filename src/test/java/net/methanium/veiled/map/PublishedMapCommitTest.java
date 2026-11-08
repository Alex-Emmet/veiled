package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import net.methanium.veiled.acoustic.*;
import net.methanium.veiled.world.WorldHost;

class PublishedMapCommitTest {
    @TempDir Path root;

    @Test void metadataCommitAdvancesRevisionWithoutTouchingWorldsOrCompiledArtifacts() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var previous = MapStoreTest.map("village", 7);
        maps.save(previous);
        var draft = MapDraft.from(previous); draft.setDisplayName("Renamed village");
        var next = draft.build(8).withArtifactRevision(7);
        assertTrue(next.sameGeometryAs(previous));
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> { throw new AssertionError("Metadata save called " + method.getName()); });
        new MapRevisionCommitter(worlds, artifacts, transactions).commitMetadataAsync(next,
            MapSaveTransaction.SaveKind.PUBLISHED, () -> {
                assertEquals(7, transactions.loadAll().getFirst().targetDefinition().artifactRevision());
                maps.save(next);
            }).join();
        assertEquals(next, new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService()).require("village"));
        assertTrue(transactions.loadAll().isEmpty());
        draft.setPlayArea(new RectangleArea(-10, -10, 10, 10));
        assertFalse(draft.build(9).sameGeometryAs(next));
    }

    @Test void lobbyPublicationWithoutNavigationCannotCreateATransaction() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var draft = MapDraft.lobby("lobby", "Lobby", "lobby", new CircularPlayArea(0, 0, 32),
            new PositionRegion(0, 64, 0, 0, 0, 1));
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> { throw new AssertionError("Invalid publication called " + method.getName()); });
        var committer = new MapRevisionCommitter(worlds, artifacts, transactions);
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> committer.commitPublishedAsync(null, draft.build(1), topology,
            () -> fail("Invalid publication committed metadata")));
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void lobbyMetadataCannotReuseMissingArtifacts() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var draft = MapDraft.lobby("lobby", "Lobby", "lobby", new CircularPlayArea(0, 0, 32),
            new PositionRegion(0, 64, 0, 0, 0, 1));
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("submitArtifact")) return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, arguments);
                throw new AssertionError("Missing artifacts called " + method.getName());
            });
        var pending = new MapRevisionCommitter(worlds, artifacts, transactions).commitMetadataAsync(
            draft.build(2).withArtifactRevision(1), MapSaveTransaction.SaveKind.PUBLISHED,
            () -> fail("Missing artifacts committed metadata"));
        assertThrows(java.util.concurrent.CompletionException.class, pending::join);
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void publishesTemplateAndAcousticsBeforeMapAndCachesOnlyAfterCommit() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var definition = MapStoreTest.map("village", 7);
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        var calls = new ArrayList<String>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                calls.add(method.getName());
                if (method.getName().equals("submitArtifact")) return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, arguments);
                if (method.getName().equals("publishEditorWorldAsync")) {
                    assertEquals(MapSaveTransaction.Stage.PREPARED, transactions.loadAll().getFirst().stage());
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                } else if (method.getName().equals("publishMatchTemplateAsync")) {
                    assertTrue(transactions.loadAll().getFirst().requirements().matchTemplateRequired());
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                } else if (method.getName().equals("publishCompiledAcoustics")) {
                    assertSame(topology.grid(), ((AcousticTopology) arguments[1]).grid());
                    assertTrue(((AcousticTopology) arguments[1]).requiresMatchTemplate());
                    assertEquals("map", calls.get(calls.size() - 2));
                } else fail("Unexpected world operation " + method.getName());
                return null;
            });
        new MapRevisionCommitter(worlds, artifacts, transactions).commitPublished(null, definition, topology, () -> {
            assertTrue(artifacts.exists("village", 7));
            assertEquals(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED, transactions.loadAll().getFirst().stage());
            assertEquals(MapSaveTransaction.SaveKind.PUBLISHED, transactions.loadAll().getFirst().kind());
            calls.add("map");
        });
        assertEquals(java.util.List.of("publishEditorWorldAsync", "publishMatchTemplateAsync", "submitArtifact", "map", "publishCompiledAcoustics"), calls);
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void failedMapCommitRetainsRecoveryTransactionAndDoesNotCache() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("submitArtifact")) return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, arguments);
                assertTrue(java.util.Set.of("publishEditorWorldAsync", "publishMatchTemplateAsync").contains(method.getName()));
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            });
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        assertThrows(IllegalStateException.class, () -> new MapRevisionCommitter(worlds, artifacts, transactions)
            .commitPublished(null, MapStoreTest.map("village", 7), topology, () -> { throw new IllegalStateException("map write failed"); }));
        assertTrue(artifacts.exists("village", 7));
        assertEquals(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED, transactions.loadAll().getFirst().stage());
    }

    @Test void asynchronousCopyFailureRecoversWithoutReplacingThePreviousRevision() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var templates = new net.methanium.veiled.world.WorldTemplateStore(root.resolve("templates"));
        var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var previous = MapStoreTest.map("village", 6);
        maps.save(previous);
        var copying = new java.util.concurrent.CompletableFuture<Void>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                assertEquals("publishEditorWorldAsync", method.getName());
                return copying;
            });
        var committer = new MapRevisionCommitter(worlds, artifacts, transactions, Runnable::run,
            id -> new MapSaveRecovery(maps, templates, artifacts, transactions).recover(id));
        var definition = MapStoreTest.map("village", 7);
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        var saved = committer.commitPublishedAsync(null, definition, topology, () -> maps.save(definition));
        assertFalse(saved.isDone());
        assertEquals(previous, maps.get("village"));
        copying.completeExceptionally(new IllegalStateException("copy failed"));
        assertThrows(java.util.concurrent.CompletionException.class, saved::join);
        assertEquals(previous, maps.get("village"));
        assertFalse(artifacts.exists("village", 7));
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void obsoleteDraftCleanupFailureCannotUndoCommittedMetadata() throws Exception {
        var directory = root.resolve("maps");
        var maps = new MapRepository(new MapStore(directory), new MapValidationService());
        // A nonempty directory makes deleteIfExists fail after map.json has already been renamed.
        java.nio.file.Files.createDirectories(directory.resolve("village/draft.json/blocked"));
        var definition = MapStoreTest.map("village", 7);
        maps.save(definition);
        assertEquals(definition, maps.get("village"));
        assertEquals(definition, new MapRepository(new MapStore(directory), new MapValidationService()).get("village"));
    }
}
