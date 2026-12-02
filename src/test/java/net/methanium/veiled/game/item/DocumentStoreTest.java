package net.methanium.veiled.game.item;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.document.NotebookOperationOutcome;
import net.methanium.veiled.game.items.document.NotebookService;
import net.methanium.veiled.game.items.document.SealService;
import net.methanium.veiled.game.items.item.ItemApplicationService;
import net.methanium.veiled.game.items.item.model.ItemCreation;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import org.junit.jupiter.api.Test;

class DocumentStoreTest {
    @Test
    void tearOutReplaysTheCommittedRevisionAfterSealing() {
        var fixture = ItemFixture.create();
        var actor = fixture.actor();
        var items = fixture.items();
        var documents = new DocumentStore();
        var notebooks = new NotebookService(documents, items);
        var seals = new SealService(documents, items);
        var operations = new ItemApplicationService(items, null, seals, null, null, null, notebooks);
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(actor, 0), 0, 1);
        var seal = items.create(ItemKind.SEAL, new ItemLocation.Held(actor, 2), 0, 1);
        var state = notebooks.initialize(notebook.id(), actor);
        var saved = notebooks.edit(actor, notebook.id(), 0, 0, "Original text");
        var request = UUID.randomUUID();

        var torn = assertInstanceOf(NotebookOperationOutcome.TornOut.class,
            operations.tearOutPage(actor, request, notebook.id(), 0, 1, saved.revision(), 2));

        assertEquals(state.pageIds().getFirst(), torn.pageId());
        assertEquals(saved.revision() + 1, torn.revision());
        assertEquals(torn.revision(), documents.require(torn.pageId()).revision());
        assertEquals(saved.text(), documents.require(torn.pageId()).text());
        assertEquals(torn.pageId(), documents.documentForItem(torn.itemId()));
        assertNull(documents.notebook(notebook.id()).pageIds().getFirst());

        seals.seal(actor, torn.itemId(), seal.id(), DocumentRecord.Kind.LETTER, UUID.randomUUID(), 3);

        assertEquals(torn.revision() + 1, documents.require(torn.pageId()).revision());
        assertEquals(torn, operations.tearOutPage(actor, request, notebook.id(), 0, 1, saved.revision(), 4, false));
    }

    @Test
    void detachedNotebookPageBecomesImmutableAndLeavesAnEmptyPosition() {
        DocumentStore documents = new DocumentStore();
        var notebook = documents.createNotebook(UUID.randomUUID());
        UUID pageId = notebook.pageIds().get(4);
        UUID author = UUID.randomUUID();
        documents.edit(pageId, 0, "The original text");
        documents.detach(pageId, author);
        documents.replaceNotebook(notebook.tearOut(4));

        assertEquals(null, documents.notebook(notebook.itemId()).pageIds().get(4));
        assertThrows(IllegalStateException.class, () -> documents.edit(pageId, 1, "Changed later"));
    }

    @Test
    void preparedTearOutRejectsAfterAnotherPageWasRemoved() {
        var fixture = ItemFixture.create();
        var items = fixture.items();
        var documents = new DocumentStore();
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var state = documents.createNotebook(notebook.id());
        var page = documents.require(state.pageIds().getFirst());
        var pageItem = new ItemCreation(UUID.randomUUID(), ItemKind.TORN_PAGE,
            new ItemLocation.Held(fixture.actor(), 1), 0);
        var tearOut = documents.prepareNotebookTearOut(state.tearOut(0), page.detach(fixture.actor()),
            pageItem.id(), page.revision());

        var newerNotebook = state.tearOut(1);
        documents.replaceNotebook(newerNotebook);
        assertThrows(IllegalStateException.class,
            () -> items.applyAndCreate(java.util.List.of(), java.util.List.of(pageItem), 2, tearOut));

        assertEquals(page, documents.require(page.id()));
        assertEquals(newerNotebook, documents.notebook(notebook.id()));
        assertThrows(IllegalArgumentException.class, () -> documents.documentForItem(pageItem.id()));
        assertThrows(IllegalArgumentException.class, () -> items.require(pageItem.id()));
    }
}
