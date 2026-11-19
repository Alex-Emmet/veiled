package net.methanium.veiled.game.item;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentStore;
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
}
