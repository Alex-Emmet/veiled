package net.methanium.veiled.map;

import net.methanium.veiled.map.fixtures.MapFixtures;

import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationCheckpoint;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;

import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import net.methanium.veiled.infrastructure.world.*;

class PublicationCheckpointTest {
    @TempDir Path root;
    private final net.methanium.veiled.map.persistence.MapStorageCoordinator storage = new net.methanium.veiled.map.persistence.MapStorageCoordinator();
    @org.junit.jupiter.api.AfterEach void closeStorage() { storage.close(); }

    @org.junit.jupiter.api.Test
    void adoptingCapturedBaselineKeepsLaterMetadataAndWorldEditsDirty() {
        var draft = net.methanium.veiled.map.authoring.MapDraft.from(MapFixtures.map("village", 1));
        var document = new net.methanium.veiled.map.authoring.MapEditorDocument(draft, 1, true);
        var workspace = new net.methanium.veiled.map.authoring.MapEditorWorkspace(java.util.UUID.randomUUID(), document);
        document.mutate(edit -> edit.setDisplayName("Captured"));
        var captured = document.snapshot();
        document.mutate(edit -> edit.setDisplayName("Later"));

        workspace.markSaved(2, 4, captured);

        assertEquals(2, document.baseMapRevision());
        assertEquals("Later", document.draft().displayName());
        assertTrue(document.dirty());
        assertTrue(workspace.hasWorldChanges(5));
        assertFalse(workspace.hasWorldChanges(4));
        document.undo();
        assertFalse(document.dirty());
        assertTrue(workspace.hasUnsavedChanges(5));
    }

    @TestFactory
    Stream<DynamicTest> interruptedPublicationKeepsExactlyTheCommittedRevision() {
        return Stream.of(PublicationCheckpoint.values()).flatMap(checkpoint -> Stream.of(false, true)
            .map(async -> DynamicTest.dynamicTest(checkpoint + ":async=" + async, () -> {
                Path directory = root.resolve(checkpoint + "-" + async);
                var maps = new MapRepository(new MapStore(directory.resolve("maps")), new MapValidationService());
                var templates = new WorldTemplateStore(directory.resolve("templates"));
                var acoustics = new AcousticArtifactStore(directory.resolve("acoustics"));
                var transactions = new MapSaveTransactionStore(directory.resolve("transactions"));
                Path source = Files.createDirectories(directory.resolve("source/region")).getParent();
                Files.writeString(source.resolve("region/data"), "previous revision");
                Files.writeString(source.resolve("region/r.0.0.mca"), "previous revision");
                templates.publish("village", 1, source, "minecraft:overworld");
                var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
                acoustics.save("village", 1, topology);
                maps.save(MapFixtures.map("village", 1));
                Files.writeString(source.resolve("region/data"), "new revision");
                Files.writeString(source.resolve("region/r.0.0.mca"), "new revision");
                var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "submitArtifact" -> { return MapFixtures.submitArtifact(arguments); }
                            case "publishEditorWorld" -> templates.publish("village", 2, source, "minecraft:overworld");
                            case "publishEditorWorldAsync" -> {
                                templates.publish("village", 2, source, "minecraft:overworld");
                                return java.util.concurrent.CompletableFuture.completedFuture(null);
                            }
                            case "publishCompiledAcoustics" -> { }
                            case "publishMatchTemplateAsync" -> {
                                templates.matchVariants().publish("village", 2, source, "minecraft:overworld");
                                return java.util.concurrent.CompletableFuture.completedFuture(null);
                            }
                            default -> fail(method.getName());
                        }
                        return null;
                    });
                var committer = new MapRevisionCommitter(worlds, acoustics, transactions, storage, Runnable::run,
                    (reservation, id) -> java.util.concurrent.CompletableFuture.completedFuture(false), reached -> { if (reached == checkpoint) throw new IllegalStateException("interrupted at " + reached); });
                var next = MapFixtures.map("village", 2);
                var spawn = next.daySpawn();
                var node = new net.methanium.veiled.infrastructure.navigation.graph.NavigationNode(0,
                    new net.minecraft.world.phys.Vec3(spawn.x(), spawn.y(), spawn.z()));
                var published = async ? new net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult(topology, new net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph(2,
                    net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph.STANDARD_PLAYER,
                    java.util.List.of(node), java.util.List.of(java.util.List.of()), java.util.List.of())) : new net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult(topology);
                if (async) assertThrows(RuntimeException.class,
                    () -> MapRevisionCommitter.requireComplete(committer.commitPublishedAsync(null, next, published, testMetadata(next, () -> maps.save(next))).join()));
                else assertThrows(RuntimeException.class,
                    () -> committer.commitPublished(null, next, topology, testMetadata(next, () -> maps.save(next))));

                var restarted = new MapRepository(new MapStore(directory.resolve("maps")), new MapValidationService());
                var recovery = new MapSaveRecovery(restarted, templates, acoustics, transactions);
                recovery.recover();
                long committed = checkpoint.ordinal() >= PublicationCheckpoint.MAP_METADATA_COMMITTED.ordinal() ? 2 : 1;
                assertEquals(committed, restarted.require("village").revision());
                assertTrue(templates.validate("village", committed, true).valid());
                assertTrue(acoustics.exists("village", committed));
                assertEquals(committed == 2, templates.exists("village", 2));
                assertEquals(committed == 2, acoustics.exists("village", 2));
                assertEquals(async && committed == 2, acoustics.navigationArtifacts().exists("village", 2));
                assertEquals(committed == 2, templates.matchVariants().exists("village", 2));
                assertTrue(transactions.loadAll().isEmpty());
                recovery.recover();
                assertEquals(committed, restarted.require("village").revision());
            })));
    }

    private static net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit testMetadata(
            net.methanium.veiled.map.model.MapDefinition definition, Runnable commit) {
        return new net.methanium.veiled.map.persistence.MapRevisionCommitter.MetadataCommit(
            () -> {}, () -> { commit.run(); return new net.methanium.veiled.map.persistence.MapRepository.PersistedDefinition(definition, false); }, ignored -> {});
    }
}
