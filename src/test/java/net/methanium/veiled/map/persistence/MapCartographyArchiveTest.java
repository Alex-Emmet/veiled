package net.methanium.veiled.map.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapCartographyArchiveTest {
    @TempDir Path root;

    @Test
    void savesAndReopensCartographyBeyondTheOldTransferBudget() throws IOException {
        var definition = MapFixtures.map("large", 1).withCartography(MapFixtures.largeCartography());
        var store = new MapStore(root);
        store.save(definition);
        store.saveDraft(definition.withArtifactRevision(1));

        Path directory = root.resolve(definition.id());
        var source = StrictJson.read(directory.resolve("map.json"), MapStore.MAX_DOCUMENT_BYTES);
        var checkpoint = StrictJson.read(directory.resolve("draft.json"), MapStore.MAX_DOCUMENT_BYTES);
        assertFalse(source.has("cartography"));
        assertFalse(checkpoint.has("cartography"));
        var archive = MapCartographyFiles.reference(source);
        assertNotNull(archive);
        assertEquals(archive, MapCartographyFiles.reference(checkpoint));
        assertTrue(archive.bytes() > CartographyLimits.DOCUMENT_BYTES);

        var opened = new MapStore(root).loadAll();
        assertTrue(opened.problems().isEmpty());
        assertEquals(1, opened.current().size());
        assertEquals(1, opened.drafts().size());
        for (var map : List.of(opened.current().getFirst(), opened.drafts().getFirst())) {
            var pixels = map.cartography().page("base").drawing().pixels();
            assertFalse(pixels.resident());
            assertEquals(720, pixels.tiles().size());
            assertEquals(0xFFA0513A, pixels.sample(0, 0));
            assertEquals(0xFFD0B480, pixels.sample(15 * 32 + 1, 22 * 32));
            assertEquals(0, pixels.sample(16 * 32, 22 * 32));
        }

        Files.write(archive.path(directory), new byte[]{7}, StandardOpenOption.APPEND);
        assertThrows(IOException.class, () -> new MapStore(root).persistedDefinitions(definition.id()));
        store.delete(definition.id());
        assertFalse(Files.exists(archive.path(directory)));
        var leasedPixels = opened.current().getFirst().cartography().page("base").drawing().pixels();
        assertEquals(0xFFD0B480, leasedPixels.sample(31 * 32 + 1, 21 * 32));
    }

    @Test
    void ownedFileAndStreamReadsReleaseTheirLazyBacking() throws IOException {
        var archive = root.resolve("owned.bin");
        CartographyArchive.write(archive, MapFixtures.largeCartography());
        var reference = MapCartographyFiles.inspect(archive);

        try (var input = Files.newInputStream(archive)) {
            for (var opened : List.of(CartographyArchive.openVerified(archive, reference),
                    CartographyArchive.openVerified(input, reference))) {
                var pixels = opened.document().page("base").drawing().pixels();
                try (opened) {
                    assertEquals(0xFFA0513A, pixels.sample(0, 0));
                }
                assertThrows(UncheckedIOException.class, () -> pixels.sample(31 * 32 + 1, 21 * 32));
            }
        }
    }

    @Test
    void editorBackingSurvivesCatalogueReplacementUntilItsLastReaderRetires() throws Exception {
        var store = new MapStore(root);
        var definition = MapFixtures.map("draft", 1).withCartography(MapFixtures.largeCartography());
        store.saveDraft(definition);
        var repository = new MapRepository(store, new MapValidationService());
        var editor = repository.retainCartography(repository.getDraft(definition.id()));
        var reader = editor.retain();
        var pixels = reader.document().page("base").drawing().pixels();

        store.saveDraft(definition.withCartography(null));
        repository.reload();
        editor.retire().get(5, TimeUnit.SECONDS);
        assertThrows(IllegalStateException.class, editor::retain);
        assertEquals(0xFFA0513A, pixels.sample(0, 0));

        reader.retire().get(5, TimeUnit.SECONDS);
        assertThrows(UncheckedIOException.class, () -> pixels.sample(31 * 32 + 1, 21 * 32));
        repository.closePathSource().get(5, TimeUnit.SECONDS);
    }

    @Test
    void readsInlineLegacyCartographyAndReferencesItOnTheNextSave() throws IOException {
        var map = MapFixtures.map("legacy", 1).withCartography(book(PixelLayer.empty()));
        var path = Files.createDirectories(root.resolve(map.id())).resolve("map.json");
        Files.writeString(path, MapJson.create().toJson(map));

        var reopened = new MapStore(root).loadAll().current().getFirst();
        assertEquals(map.cartography(), reopened.cartography());
        new MapStore(root).save(reopened);
        var metadata = StrictJson.read(path, MapStore.MAX_DOCUMENT_BYTES);
        assertNotNull(MapCartographyFiles.reference(metadata));
        assertFalse(metadata.has("cartography"));
    }

    private static CartographyDefinition book(PixelLayer pixels) {
        return new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(
            new MapPage("base", "Base page", 1024, 1024, new MapProjection(0, 0, 0, 0, 1, 1),
                new MapDrawing(pixels, List.of()), List.of(), List.of())));
    }
}
