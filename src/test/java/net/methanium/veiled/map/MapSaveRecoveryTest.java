package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.methanium.veiled.world.WorldTemplateStore;

class MapSaveRecoveryTest {
    @TempDir Path root;

    @Test
    void removesOrphanPublishedRevision() throws Exception {
        var fixture = new Fixture(root);
        fixture.maps.save(MapStoreTest.map("village", 1));
        fixture.prepare(2);
        fixture.publish(2);

        fixture.recover();

        assertFalse(fixture.templates.exists("village", 2));
        assertTrue(fixture.transactions.loadAll().isEmpty());
    }

    @Test
    void clearsPreparedTransactionWithoutPublication() {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        fixture.recover();
        assertTrue(fixture.transactions.loadAll().isEmpty());
    }

    @Test
    void clearsCompletedTransactionButRetainsPublishedRevision() throws Exception {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        fixture.publish(1);
        fixture.maps.save(MapStoreTest.map("village", 1));
        fixture.recover();
        assertTrue(fixture.templates.exists("village", 1));
        assertTrue(fixture.transactions.loadAll().isEmpty());
    }

    @Test
    void committedMapWithoutTemplateFailsVisibly() {
        var fixture = new Fixture(root);
        fixture.prepare(1);
        fixture.maps.save(MapStoreTest.map("village", 1));
        assertThrows(IllegalStateException.class, fixture::recover);
        assertFalse(fixture.transactions.loadAll().isEmpty());
    }

    private static class Fixture {
        final Path root;
        final MapRepository maps;
        final WorldTemplateStore templates;
        final MapSaveTransactionStore transactions;

        Fixture(Path root) {
            this.root = root;
            maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService());
            templates = new WorldTemplateStore(root.resolve("templates"));
            transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        }

        void prepare(long revision) {
            MapDefinition map = MapStoreTest.map("village", revision);
            transactions.write(new MapSaveTransaction(map.id(), map.worldTemplateId(), revision,
                map, MapSaveTransaction.Stage.PREPARED));
        }

        void publish(long revision) throws Exception {
            Path dimension = Files.createDirectories(root.resolve("source/region"));
            Files.writeString(dimension.resolve("r.0.0.mca"), "region");
            templates.publish("village", revision, dimension.getParent(), "minecraft:overworld");
        }

        void recover() { new MapSaveRecovery(maps, templates, transactions).recover(); }
    }
}
