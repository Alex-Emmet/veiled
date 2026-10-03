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

    @Test void publishesTemplateAndAcousticsBeforeMapAndCachesOnlyAfterCommit() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var definition = MapStoreTest.map("village", 7);
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        var calls = new ArrayList<String>();
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> {
                calls.add(method.getName());
                if (method.getName().equals("publishEditorWorld")) {
                    assertEquals(MapSaveTransaction.Stage.PREPARED, transactions.loadAll().getFirst().stage());
                } else if (method.getName().equals("publishCompiledAcoustics")) {
                    assertSame(topology, arguments[1]);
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
        assertEquals(java.util.List.of("publishEditorWorld", "map", "publishCompiledAcoustics"), calls);
        assertTrue(transactions.loadAll().isEmpty());
    }

    @Test void failedMapCommitRetainsRecoveryTransactionAndDoesNotCache() {
        var artifacts = new AcousticArtifactStore(root.resolve("acoustics"));
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> { assertEquals("publishEditorWorld", method.getName()); return null; });
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        assertThrows(IllegalStateException.class, () -> new MapRevisionCommitter(worlds, artifacts, transactions)
            .commitPublished(null, MapStoreTest.map("village", 7), topology, () -> { throw new IllegalStateException("map write failed"); }));
        assertTrue(artifacts.exists("village", 7));
        assertEquals(MapSaveTransaction.Stage.ACOUSTICS_PUBLISHED, transactions.loadAll().getFirst().stage());
    }
}
