package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.fixtures.MapFixtures.largeCartography;
import static net.methanium.veiled.map.fixtures.MapFixtures.map;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapStorageException;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NamedDraftCartographyTest {
    private static final int INK = 0xFF294C60;
    private static final int NEW_INK = 0xFF855540;

    @TempDir Path root;

    @Test
    void checkpointEncodesOnlyChangedPagesAndRollsBackRevisionConflict() throws Exception {
        var storage = root.resolve("source");
        var reads = new AtomicInteger();
        var rows = new CartographyRows<MapElement>(MapElement::id) {
            @Override public int size() { return 1; }
            @Override public MapElement get(int index) {
                Objects.checkIndex(index, 1);
                reads.incrementAndGet();
                return new MapElement.Label("label", new MapPoint(1, 1), "Camp", INK);
            }
        };
        var untouched = page("legend", 0, rows);
        var first = map("village", 1).withCartography(book(page("base", INK, List.of()), untouched));
        var second = map("village", 2).withCartography(book(page("base", NEW_INK, List.of()), untouched));
        try (var opened = new OpenSource(storage)) {
            opened.maps.saveDraft(first);
            assertTrue(reads.getAndSet(0) > 0);
            opened.maps.saveDraft(second);
            assertEquals(0, reads.get());
            var conflict = second.withCartography(book(first.cartography().page("base"), untouched));
            assertThrows(MapStorageException.class, () -> opened.maps.saveDraft(conflict));
            assertEquals(second, opened.source.persistedDraft("village").orElseThrow());
        }

        try (var database = H2SourceDatabase.open(storage.resolve("database"), 1)) {
            int retained = database.read(connection -> Jdbc.one(connection,
                "SELECT COUNT(*) FROM map_storage.cartography_block", row -> row.getInt(1)));
            assertEquals(4, retained);
        }
    }

    @Test
    void opensMonolithicDraftAndConvertsItOnTheNextRevision() throws Exception {
        var storage = root.resolve("source");
        var first = map("village", 1).withCartography(book(page("base", INK, List.of()), page("legend", 0, List.of())));
        try (var database = H2SourceDatabase.create(Files.createDirectories(storage.resolve("database")), 1)) {
            var head = NamedMapDrafts.create(database, first, false);
            try (var document = NamedMapDrafts.encode(first); var archive = document.open()) {
                database.read(connection -> H2Transactions.write(connection, tx -> {
                    NamedMapDrafts.save(tx, head.mapId(), first, document, archive);
                    return null;
                }));
            }
        }

        try (var opened = new OpenSource(storage)) {
            assertEquals(first, opened.maps.requireEditable("village"));
            opened.maps.saveDraft(first);
            var next = map("village", 2).withCartography(first.cartography());
            opened.maps.saveDraft(next);
            assertEquals(next, opened.source.persistedDraft("village").orElseThrow());
        }

        try (var database = H2SourceDatabase.open(storage.resolve("database"), 1)) {
            boolean paged = database.read(connection -> Jdbc.one(connection,
                "SELECT cartography IS NULL FROM map_storage.named_map WHERE name = 'village'", row -> row.getBoolean(1)));
            assertTrue(paged);
        }
    }

    @Test
    void reusesAnUntouchedStripeAndOverlayBlockWithinAChangedPage() throws Exception {
        var storage = root.resolve("source");
        var reads = new AtomicInteger();
        var labels = CartographyRows.fromStorageBlocks(List.of(List.of(label("old")), new AbstractList<MapElement>() {
            @Override public int size() { return 1; }
            @Override public MapElement get(int index) {
                Objects.checkIndex(index, size());
                reads.incrementAndGet();
                return label("retained");
            }
        }), MapElement::id);
        var raster = PixelLayer.empty().paint(List.of(new PixelSpan(0, 0, 1, INK), new PixelSpan(512, 0, 1, INK)), 1024, 32);
        var first = page("base", 1024, 32, raster, labels);
        var changed = raster.paint(List.of(new PixelSpan(0, 0, 1, NEW_INK)), 1024, 32);
        var second = page("base", 1024, 32, changed, labels.edit(0, null));
        try (var opened = new OpenSource(storage)) {
            opened.maps.saveDraft(map("village", 1).withCartography(single(first)));
            assertTrue(reads.getAndSet(0) > 0);
            opened.maps.saveDraft(map("village", 2).withCartography(single(second)));
            assertEquals(0, reads.get());
        }

        String stripe = PackageHashes.sha256(DraftCartographyCodec.RASTER.encode(List.of(raster.tile(16, 0))));
        String retained = PackageHashes.sha256(DraftCartographyCodec.ELEMENTS.encode(List.of(label("retained"))));
        try (var database = H2SourceDatabase.open(storage.resolve("database"), 1)) {
            var hashes = database.read(connection -> Jdbc.rows(connection,
                "SELECT block_hash FROM map_storage.cartography_slot WHERE page_id = 'base' ORDER BY slot", row -> row.getString(1)));
            assertEquals(4, hashes.size());
            assertEquals(stripe, hashes.get(2));
            assertEquals(retained, hashes.getLast());
        }
    }

    @Test
    void addsBlockTablesToVersionOneDraftsAndRejectsCorruption() throws Exception {
        var storage = root.resolve("source");
        var first = map("village", 1).withCartography(single(page("base", INK, List.of())));
        try (var database = H2SourceDatabase.create(Files.createDirectories(storage.resolve("database")), 1)) {
            var head = NamedMapDrafts.create(database, first, false);
            database.read(connection -> {
                H2Transactions.write(connection, tx -> {
                    try {
                        var json = NamedDraftCartography.checkpointArchives(tx, head.mapId(), first, null, null);
                        Jdbc.update(tx, "UPDATE map_storage.named_map SET draft_json = ?, draft_revision = 1", json);
                        return null;
                    } catch (IOException failure) {
                        throw new SQLException("Could not seed format-1 draft", failure);
                    }
                });
                Jdbc.update(connection, "DROP TABLE map_storage.cartography_slot");
                Jdbc.update(connection, "DROP TABLE map_storage.cartography_block");
                Jdbc.update(connection, "DROP CONSTANT map_storage.cartography_layout_version");
                return null;
            });
        }

        try (var opened = new OpenSource(storage)) {
            assertEquals(first, opened.maps.requireEditable(first.id()));
            opened.maps.saveDraft(first);
            var next = map(first.id(), 2).withCartography(first.cartography());
            opened.maps.saveDraft(next);
            assertEquals(next, opened.source.persistedDraft(first.id()).orElseThrow());
        }
        try (var database = H2SourceDatabase.open(storage.resolve("database"), 1)) {
            assertEquals(1, database.read(connection -> Jdbc.update(connection, """
                UPDATE map_storage.cartography_block SET content = ? WHERE block_hash IN (
                    SELECT block_hash FROM map_storage.cartography_slot WHERE slot = 65536
                )
                """, new byte[] {1, 1})).intValue());
        }
        assertThrows(SQLException.class, () -> PathSourceStorage.open(storage, 1, 4));
    }

    @Test
    void refusesIncompleteMarkedLayoutWithoutInstallingTheMissingTable() throws Exception {
        var directory = Files.createDirectory(root.resolve("damaged-layout"));
        try (var database = H2SourceDatabase.create(directory, 1)) {
            database.read(connection -> Jdbc.update(connection, "DROP TABLE map_storage.cartography_slot"));
        }

        var failure = assertThrows(SQLException.class, () -> H2SourceDatabase.open(directory, 1));
        assertEquals("H2 named map schema differs", failure.getMessage());
        assertThrows(SQLException.class, () -> H2SourceDatabase.open(directory, 1));
    }

    @Test
    void undoRetainsAnOpenedPageAcrossCheckpointPruningAndDatabaseClose() throws Exception {
        var storage = root.resolve("source");
        var backup = Files.createDirectory(root.resolve("backup"));
        var legend = page("legend", 0, List.of());
        var first = map("village", 1).withCartography(book(largeCartography().pages().getFirst(), legend));
        try (var opened = new OpenSource(storage)) {
            opened.maps.saveDraft(first);
        }

        MapEditorDocument document;
        try (var opened = new OpenSource(storage)) {
            var previous = opened.maps.requireEditable("village");
            document = new MapEditorDocument(MapDraft.from(previous.withCartography(null)), previous.revision(), true);
            assertTrue(document.mutate(draft -> draft.setCartography(previous.cartography()), "Cartographer"));
            var oldPixels = previous.cartography().page("base").drawing().pixels();
            for (int y = 0; y < 128; y += 32) {
                oldPixels.sample(0, y);
                oldPixels.sample(512, y);
            }
            var changed = book(page("base", 0, List.of()), previous.cartography().page("legend"));
            assertTrue(document.mutate(draft -> draft.setCartography(changed), "Cartographer"));
            opened.maps.saveDraft(map("village", 2).withCartography(changed));
            assertInstanceOf(H2PublicationRepository.class, opened.source.publications()).backup(backup);
        }

        assertTrue(document.undoCartography());
        assertEquals(0xFFA0513A, document.snapshot().cartography().page("base").drawing().pixels().sample(0, 0));
        assertTrue(document.redoCartography());
        assertEquals(0, document.snapshot().cartography().page("base").drawing().pixels().sample(0, 0));

        var restored = root.resolve("restored");
        H2PublicationRepository.restore(backup, Files.createDirectories(restored.resolve("database")));
        try (var opened = new OpenSource(restored)) {
            var draft = opened.maps.requireEditable("village");
            assertEquals(2, draft.revision());
            assertEquals(0, draft.cartography().page("base").drawing().pixels().sample(0, 0));
            assertEquals(legend, draft.cartography().page("legend"));
        }
    }

    private final class OpenSource implements AutoCloseable {
        private final PathSourceStorage source;
        private final MapRepository maps;

        OpenSource(Path storage) throws IOException, SQLException {
            source = PathSourceStorage.open(storage, 1, 4);
            try {
                maps = new MapRepository(new MapStore(root.resolve("legacy")), new MapValidationService(), source);
            } catch (RuntimeException failure) {
                close();
                throw failure;
            }
        }

        @Override
        public void close() {
            source.close().join();
        }
    }

    private static MapPage page(String id, int color, List<MapElement> rows) {
        var pixels = PixelLayer.empty().paint(List.of(new PixelSpan(0, 0, 1, color)), 32, 32);
        return page(id, 32, 32, pixels, rows);
    }

    private static MapPage page(String id, int width, int height, PixelLayer pixels, List<MapElement> rows) {
        return new MapPage(id, id, width, height, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(pixels, rows), List.of(), List.of());
    }

    private static MapElement label(String id) {
        return new MapElement.Label(id, new MapPoint(1, 1), id, INK);
    }

    private static CartographyDefinition single(MapPage page) {
        return new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
    }

    private static CartographyDefinition book(MapPage base, MapPage legend) {
        return new CartographyDefinition(base.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(base, legend));
    }
}
