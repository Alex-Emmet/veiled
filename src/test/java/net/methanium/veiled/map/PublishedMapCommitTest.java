package net.methanium.veiled.map;

import net.methanium.veiled.map.fixtures.MapFixtures;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;

import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.map.publication.PublicationCheckpoint;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.map.publication.PublicationProgress;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import net.methanium.veiled.infrastructure.world.WorldHost;

class PublishedMapCommitTest {
    @TempDir Path root;
    private final net.methanium.veiled.map.persistence.MapStorageCoordinator storage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
    @org.junit.jupiter.api.AfterEach void closeStorage() { storage.close(); }

    @Test void metadataCommitAdvancesRevisionWithoutTouchingWorldsOrCompiledArtifacts() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var previous = MapFixtures.map("village", 7);
        maps.save(previous);
        artifacts.save("village", 7, AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0)));
        var draft = MapDraft.from(previous); draft.setDisplayName("Renamed village");
        var next = draft.build(8).withArtifactRevision(7);
        assertTrue(next.sameGeometryAs(previous));
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("submitArtifact")) return MapFixtures.submitArtifact(arguments);
                throw new AssertionError("Metadata save called " + method.getName());
            });
        MapRevisionCommitter.requireComplete(new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> java.util.concurrent.CompletableFuture.completedFuture(false),
            net.methanium.veiled.map.publication.PublicationFaultInjector.NONE).commitMetadataAsync(next, previous,
            MapSaveTransaction.SaveKind.PUBLISHED, testMetadata(next, () -> {
                var tx = transactions.loadAll().getFirst();
                assertEquals(7, tx.targetDefinition().artifactRevision());
                assertNotNull(tx.acousticReceipt());
                maps.save(next);
            })).join());
        assertEquals(next, new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService()).require("village"));
        assertTrue(transactions.loadAll().isEmpty());
        draft.setPlayArea(new RectangleArea(-10, -10, 10, 10));
        assertFalse(draft.build(9).sameGeometryAs(next));
    }

    private record LobbyFixture(AcousticArtifactStore artifacts, MapSaveTransactionStore transactions, MapDraft draft) {}

    private LobbyFixture lobbyFixture() {
        return new LobbyFixture(new AcousticArtifactStore(root.resolve("acoustics")),
            new MapSaveTransactionStore(root.resolve("transactions")),
            MapDraft.lobby("lobby", "Lobby", "lobby", new CircularPlayArea(0, 0, 32),
                new PositionRegion(0, 64, 0, 0, 0, 1)));
    }

    @Test void lobbyPublicationWithoutNavigationCannotCreateATransaction() {
        var fixture = lobbyFixture();
        var artifacts = fixture.artifacts();
        var transactions = fixture.transactions();
        var draft = fixture.draft();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> { throw new AssertionError("Invalid publication called " + method.getName()); });
        var committer = new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> java.util.concurrent.CompletableFuture.completedFuture(false),
            net.methanium.veiled.map.publication.PublicationFaultInjector.NONE);
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> committer.commitPublishedAsync(null, draft.build(1), topology, testMetadata(draft.build(1), () -> fail("Invalid publication committed metadata"))));
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void lobbyMetadataCannotReuseMissingArtifacts() {
        var fixture = lobbyFixture();
        var artifacts = fixture.artifacts();
        var transactions = fixture.transactions();
        var draft = fixture.draft();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("submitArtifact")) return MapFixtures.submitArtifact(arguments);
                throw new AssertionError("Missing artifacts called " + method.getName());
            });
        var pending = new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> java.util.concurrent.CompletableFuture.completedFuture(false),
            net.methanium.veiled.map.publication.PublicationFaultInjector.NONE).commitMetadataAsync(
            draft.build(2).withArtifactRevision(1), draft.build(1), MapSaveTransaction.SaveKind.PUBLISHED,
            testMetadata(draft.build(2).withArtifactRevision(1), () -> fail("Missing artifacts committed metadata")));
        assertThrows(java.util.concurrent.CompletionException.class, () -> MapRevisionCommitter.requireComplete(pending.join()));
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void publishesTemplateAndAcousticsBeforeMapAndCachesOnlyAfterCommit() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var definition = MapFixtures.map("village", 7);
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        var calls = new ArrayList<String>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                calls.add(method.getName());
                if (method.getName().equals("submitArtifact")) return MapFixtures.submitArtifact(arguments);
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
        new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> java.util.concurrent.CompletableFuture.completedFuture(false),
            net.methanium.veiled.map.publication.PublicationFaultInjector.NONE).commitPublished(null, definition, topology, testMetadata(definition, () -> {
            assertTrue(artifacts.exists("village", 7));
            assertEquals(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED, transactions.loadAll().getFirst().stage());
            assertEquals(MapSaveTransaction.SaveKind.PUBLISHED, transactions.loadAll().getFirst().kind());
            calls.add("map");
        }));
        assertEquals(java.util.List.of("publishEditorWorldAsync", "publishMatchTemplateAsync", "submitArtifact", "map", "publishCompiledAcoustics"), calls);
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void failedMapCommitRetainsRecoveryTransactionAndDoesNotCache() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("submitArtifact")) return MapFixtures.submitArtifact(arguments);
                assertTrue(java.util.Set.of("publishEditorWorldAsync", "publishMatchTemplateAsync").contains(method.getName()));
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            });
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        assertThrows(RuntimeException.class, () -> new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> java.util.concurrent.CompletableFuture.completedFuture(false),
            net.methanium.veiled.map.publication.PublicationFaultInjector.NONE)
            .commitPublished(null, MapFixtures.map("village", 7), topology, testMetadata(MapFixtures.map("village", 7), () -> { throw new IllegalStateException("map write failed"); })));
        assertTrue(artifacts.exists("village", 7));
        assertEquals(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED, transactions.loadAll().getFirst().stage());
    }

    @Test void unreadableAcousticsCannotAdvancePublication() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var templates = new net.methanium.veiled.infrastructure.world.template.WorldTemplateStore(root.resolve("templates"));
        var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var previous = MapFixtures.map("village", 6);
        maps.save(previous);
        var definition = MapFixtures.map("village", 7);
        var grid = new AcousticGrid(0, 0, 0, 0, 0, 0);
        var rooms = AcousticTestGrid.rooms(grid);
        AcousticTestGrid.set(grid, net.minecraft.core.BlockPos.ZERO,
            net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType.AIR);
        var topology = new AcousticTopology(grid, rooms, java.util.List.of(), java.util.List.of());
        var worlds = templatePublishingWorlds();
        var committer = new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> storage.submit(reservation, () -> {
                assertEquals(MapSaveTransaction.Stage.TEMPLATE_PUBLISHED, transactions.loadAll().getFirst().stage());
                var recovery = new MapSaveRecovery(maps, templates, artifacts, transactions);
                recovery.recover(id);
                return !recovery.blocksMap(id);
            }), net.methanium.veiled.map.publication.PublicationFaultInjector.NONE);
        var outcome = committer.commitPublishedAsync(null, definition, topology,
            testMetadata(definition, () -> fail("Unreadable acoustics committed metadata"))).join();

        assertInstanceOf(net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted.class, outcome);
        assertEquals(previous, maps.get("village"));
        assertFalse(artifacts.exists("village", 7));
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void changedNavigationBlocksMetadataCommitUnderTheAcceptedOperationId() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var definition = MapFixtures.map("changed-navigation", 7);
        var trace = new PreparationTrace(java.util.UUID.randomUUID());
        var checked = new java.util.concurrent.atomic.AtomicBoolean();
        var worlds = templatePublishingWorlds();
        var graph = new NavigationGraph(7, NavigationGraph.STANDARD_PLAYER,
            java.util.List.of(new NavigationNode(0, new net.minecraft.world.phys.Vec3(0, 64, 0))),
            java.util.List.of(java.util.List.of()), java.util.List.of());
        var products = new MapCompilationResult(AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0)), graph);
        var committer = new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> java.util.concurrent.CompletableFuture.completedFuture(false), checkpoint -> {
                if (checkpoint != PublicationCheckpoint.NAVIGATION_PUBLISHED) return;
                assertEquals(trace.operation(), transactions.loadAll().getFirst().publicationId());
                var installed = artifacts.navigationArtifacts().path(definition.worldTemplateId(), definition.artifactRevision());
                try {
                    byte[] bytes = java.nio.file.Files.readAllBytes(installed);
                    bytes[bytes.length - 1] ^= 1;
                    java.nio.file.Files.write(installed, bytes);
                    checked.set(true);
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            });
        var outcome = committer.commitPublishedAsync(null, definition, products,
            testMetadata(definition, () -> fail("Changed navigation committed metadata")), PublicationProgress.NONE, trace).join();

        assertTrue(checked.get());
        var rejected = assertInstanceOf(PublicationOutcome.NotCommitted.class, outcome);
        assertInstanceOf(net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException.class,
            net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(rejected.failure()));
    }

    @Test void asynchronousCopyFailureRecoversWithoutReplacingThePreviousRevision() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var templates = new net.methanium.veiled.infrastructure.world.template.WorldTemplateStore(root.resolve("templates"));
        var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
        var previous = MapFixtures.map("village", 6);
        maps.save(previous);
        var copying = new java.util.concurrent.CompletableFuture<Void>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                assertEquals("publishEditorWorldAsync", method.getName());
                return copying;
            });
        var committer = new MapRevisionCommitter(worlds, artifacts, transactions, storage, Runnable::run,
            (reservation, id) -> storage.submit(reservation, () -> {
                var recovery = new MapSaveRecovery(maps, templates, artifacts, transactions);
                recovery.recover(id); return !recovery.blocksMap(id);
            }), net.methanium.veiled.map.publication.PublicationFaultInjector.NONE);
        var definition = MapFixtures.map("village", 7);
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        var saved = committer.commitPublishedAsync(null, definition, topology, testMetadata(definition, () -> maps.save(definition)));
        assertFalse(saved.isDone());
        assertEquals(previous, maps.get("village"));
        copying.completeExceptionally(new IllegalStateException("copy failed"));
        assertThrows(RuntimeException.class, () -> MapRevisionCommitter.requireComplete(saved.join()));
        assertEquals(previous, maps.get("village"));
        assertFalse(artifacts.exists("village", 7));
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void obsoleteDraftCleanupFailureCannotUndoCommittedMetadata() throws Exception {
        var directory = root.resolve("maps");
        var maps = new MapRepository(new MapStore(directory), new MapValidationService());
        // A nonempty directory makes deleteIfExists fail after map.json has already been renamed.
        java.nio.file.Files.createDirectories(directory.resolve("village/draft.json/blocked"));
        var definition = MapFixtures.map("village", 7);
        maps.save(definition);
        assertEquals(definition, maps.get("village"));
        assertEquals(definition, new MapRepository(new MapStore(directory), new MapValidationService()).get("village"));
    }

    private static WorldHost templatePublishingWorlds() {
        return (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "submitArtifact" -> MapFixtures.submitArtifact(arguments);
                case "publishEditorWorldAsync", "publishMatchTemplateAsync" -> java.util.concurrent.CompletableFuture.completedFuture(null);
                default -> throw new AssertionError("Unexpected world operation " + method.getName());
            });
    }

    private static net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit testMetadata(
            net.methanium.veiled.map.model.MapDefinition definition, Runnable commit) {
        return new net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit(
            () -> {}, () -> { commit.run(); return new net.methanium.veiled.map.persistence.MapRepository.PersistedDefinition(definition, false); }, ignored -> {});
    }
}
