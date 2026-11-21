package net.methanium.veiled.game.item;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.item.model.ItemCreation;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import org.junit.jupiter.api.Test;

class DocumentStoreTest {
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
