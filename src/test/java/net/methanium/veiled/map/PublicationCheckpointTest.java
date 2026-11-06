package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import net.methanium.veiled.acoustic.*;
import net.methanium.veiled.world.*;

class PublicationCheckpointTest {
    @TempDir Path root;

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
                maps.save(MapStoreTest.map("village", 1));
                Files.writeString(source.resolve("region/data"), "new revision");
                Files.writeString(source.resolve("region/r.0.0.mca"), "new revision");
                var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "submitArtifact" -> { return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, arguments); }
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
                var committer = new MapRevisionCommitter(worlds, acoustics, transactions, Runnable::run, ignored -> {},
                    ignored -> false, reached -> { if (reached == checkpoint) throw new IllegalStateException("interrupted at " + reached); });
                var next = MapStoreTest.map("village", 2);
                var published = async ? topology.withNavigation(new net.methanium.veiled.navigation.NavigationGraph(2,
                    net.methanium.veiled.navigation.NavigationGraph.STANDARD_PLAYER, java.util.List.of(), java.util.List.of(), java.util.List.of())) : topology;
                if (async) assertThrows(RuntimeException.class,
                    () -> committer.commitPublishedAsync(null, next, published, () -> maps.save(next)).join());
                else assertThrows(RuntimeException.class,
                    () -> committer.commitPublished(null, next, topology, () -> maps.save(next)));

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
}
