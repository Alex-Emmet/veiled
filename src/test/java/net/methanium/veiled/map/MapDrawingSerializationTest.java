package net.methanium.veiled.map;

import net.methanium.veiled.map.cartography.CartographyFixtures;

import net.methanium.veiled.map.fixtures.MapFixtures;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapCartographyFiles;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapDrawingSerializationTest {
    @TempDir Path root;

    @Test void concretePrimitivesAndTypedActionsSurviveCommittedDraftAndRecoveryStores() throws Exception {
        var book = CartographyFixtures.book();
        var draft = MapDraft.from(MapFixtures.map("drawing", 1)); draft.setCartography(book);
        var definition = draft.build(2);
        var maps = new MapStore(root.resolve("maps")); maps.save(definition);
        assertEquals(definition, maps.loadAll().current().getFirst());
        maps.saveDraft(draft.build(3)); assertEquals(book, maps.loadAll().drafts().getFirst().cartography());
        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var transaction = new MapSaveTransaction(definition.id(), definition.worldTemplateId(), 2, definition,
            MapSaveTransaction.SaveKind.PUBLISHED, MapSaveTransaction.Stage.PREPARED);
        transactions.write(transaction); assertEquals(transaction, transactions.loadAll().getFirst());
        assertFalse(maps.loadAll().current().getFirst().cartography().pages().getFirst().drawing().pixels().tiles().isEmpty());
        assertInstanceOf(MapHotspotAction.OpenPage.class, transactions.loadAll().getFirst().targetDefinition().cartography().pages().getFirst().hotspots().getFirst().action());
    }
    @Test void schemaFiveRemainsOptionalAndPreservesExplicitVerticalBounds() throws Exception {
        var map = MapFixtures.map("old", 1);
        var json = MapJson.create().toJsonTree(map).getAsJsonObject(); json.addProperty("schemaVersion", 5); json.remove("cartography");
        Files.createDirectories(root.resolve("old")); Files.writeString(root.resolve("old/map.json"), json.toString());
        var loaded = new MapStore(root).loadAll().current().getFirst();
        assertEquals(MapDefinition.CURRENT_SCHEMA, loaded.schemaVersion()); assertNull(loaded.cartography()); assertFalse(loaded.hasCartography());
        assertEquals(map.verticalBounds(), loaded.verticalBounds());
        assertTrue(new MapValidationService().validateDefinition(loaded).valid());
    }
    @Test void rejectsUnknownTypesMissingFieldsAndMalformedGeometry() {
        Gson gson = MapJson.create();
        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"type\":\"future\"}", MapElement.class));
        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"type\":\"stroke\",\"id\":\"s\"}", MapElement.class));
        var element = gson.toJsonTree(CartographyFixtures.page("base").drawing().elements().getFirst(), MapElement.class).getAsJsonObject();
        element.addProperty("text", ""); assertThrows(JsonParseException.class, () -> gson.fromJson(element, MapElement.class));
        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"type\":\"teleport\"}", MapHotspotAction.class));
        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"type\":\"open_page\",\"pageId\":\"base\"}", MapHotspotAction.class));
        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"type\":\"label\",\"id\":\"label\",\"color\":-1,\"text\":\"Text\",\"position\":{\"y\":2}}", MapElement.class));
    }
    @Test void invalidPublicationLeavesCommittedCartographyAndDraftIntact() throws Exception {
        var draft = MapDraft.from(MapFixtures.map("publication", 1)); draft.setCartography(CartographyFixtures.book());
        var store = new MapStore(root); store.save(draft.build(1));
        var book = draft.cartography();
        var invalid = new MapHotspot("invalid", "Broken", CartographyFixtures.polygon(), 0, new MapHotspotAction.OpenPage("missing", new MapPoint(1, 1)));
        draft.setCartography(CartographyEdits.replacePage(book, CartographyEdits.hotspots(book.page("base"), List.of(invalid))));
        var unsaved = draft.snapshot();
        assertThrows(RuntimeException.class, () -> store.save(draft.build(2)));
        assertEquals(book, store.loadAll().current().getFirst().cartography());
        assertEquals(unsaved, draft.snapshot());
    }
    @Test void historicalSaveTransactionsMigrateTheirCompleteTargetDefinition() throws Exception {
        var definition = MapFixtures.map("recovery", 1).withCartography(CartographyFixtures.book());
        var transaction = new MapSaveTransaction("recovery", "recovery", 1, definition, MapSaveTransaction.Stage.PREPARED);
        var json = MapJson.create().toJsonTree(transaction).getAsJsonObject();
        json.getAsJsonObject("targetDefinition").addProperty("schemaVersion", 5);
        Files.writeString(root.resolve("recovery.json"), json.toString());
        var recovered = new MapSaveTransactionStore(root).loadAll().getFirst().targetDefinition();
        assertEquals(MapDefinition.CURRENT_SCHEMA, recovered.schemaVersion());
        assertEquals(definition, recovered);
    }

    @Test void largeDraftJournalOwnsAnArchiveBeyondTheInlineLimit() throws Exception {
        var base = MapFixtures.largeCartography().page("base");
        var pages = new ArrayList<MapPage>();
        pages.add(base);
        for (int page = 1; page <= 8; page++) {
            pages.add(new MapPage("page" + page, base.displayName(), base.width(), base.height(), base.projection(),
                base.drawing(), base.hotspots(), base.worldRegions()));
        }
        var book = new CartographyDefinition(base.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, pages);
        var definition = MapFixtures.map("drawing", 2).withCartography(book);
        var transaction = new MapSaveTransaction(definition.id(), definition.worldTemplateId(), 2, definition,
            MapSaveTransaction.Stage.TEMPLATE_PUBLISHED);
        var store = new MapSaveTransactionStore(root);
        store.write(transaction);

        var journal = root.resolve("drawing.json");
        var metadata = JsonParser.parseString(Files.readString(journal)).getAsJsonObject().getAsJsonObject("targetDefinition");
        assertFalse(metadata.has("cartography"));
        assertTrue(Files.size(journal) < 64 * 1024);
        var reference = MapCartographyFiles.reference(metadata);
        assertTrue(reference.bytes() > 34L * 1024 * 1024);

        var archive = reference.path(root.resolve("drawing.json.assets"));
        var reopened = new MapSaveTransactionStore(root);
        var retained = reopened.loadAll().getFirst().targetDefinition().cartography();
        assertEquals(pages.size(), retained.pages().size());
        try (var corrupt = Files.newOutputStream(archive, StandardOpenOption.APPEND)) {
            corrupt.write(1);
        }
        assertTrue(reopened.loadReport().transactions().isEmpty());
        assertEquals(1, reopened.loadReport().problems().size());
        assertTrue(Files.isRegularFile(journal));
        assertTrue(Files.isRegularFile(archive));
        reopened.delete(definition.id());
        assertFalse(Files.exists(archive));
        assertEquals(0xFFD0B480, retained.page("page8").drawing().pixels().sample(1, 0));
    }

    @Test void oversizedMetadataDoesNotInstallAnUnreadableJournal() {
        var draft = MapDraft.from(MapFixtures.map("oversized", 1));
        draft.setDisplayName("a".repeat(34 * 1024 * 1024));
        var definition = draft.build(2);
        var transaction = new MapSaveTransaction(definition.id(), definition.worldTemplateId(), 2, definition,
            MapSaveTransaction.Stage.PREPARED);
        var store = new MapSaveTransactionStore(root);

        assertThrows(IllegalStateException.class, () -> store.write(transaction));
        assertTrue(store.loadAll().isEmpty());
    }
    @Test void immutableSnapshotsPreservePagesAcrossPaintUndoRedoAndFork() {
        var original = CartographyFixtures.book();
        var document = new MapEditorDocument(MapDraft.from(MapFixtures.map("undo", 1)), 1, true);
        document.mutate(draft -> draft.setCartography(original));
        document.mutate(draft -> draft.setCartography(CartographyEdits.addPage(draft.cartography(), "tower", "Tower A")));
        var pixels = PixelLayer.empty().paint(PixelPainting.line(1, 2, 4, 5, 0xFF000000), 512, 512);
        document.mutate(draft -> draft.setCartography(CartographyEdits.replacePage(draft.cartography(),
            CartographyEdits.drawing(draft.cartography().page("tower"), new MapDrawing(pixels, List.of())))));
        assertEquals(3, document.draftRevision());
        assertTrue(document.undo()); assertNotNull(document.draft().cartography().page("tower"));
        assertTrue(document.draft().cartography().page("tower").drawing().pixels().tiles().isEmpty());
        assertTrue(document.redo()); assertEquals(5, document.draftRevision());
        assertEquals(pixels, document.draft().cartography().page("tower").drawing().pixels());
        assertThrows(UnsupportedOperationException.class, () -> original.pages().clear());
        assertEquals(document.draft().cartography(), MapDraft.fork("copy", document.draft().build()).cartography());
        assertThrows(RuntimeException.class, () -> CartographyEdits.removePage(original, "bridge"));
    }
}
