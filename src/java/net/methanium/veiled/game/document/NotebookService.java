package net.methanium.veiled.game.document;

import java.util.UUID;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.ItemService;
import net.methanium.veiled.game.item.ItemCreation;

public final class NotebookService {
    private final DocumentStore documents;
    private final ItemService items;

    public NotebookService(DocumentStore documents, ItemService items) {
        this.documents = documents;
        this.items = items;
    }

    public NotebookState initialize(UUID notebookItemId, UUID owner) {
        requireHolder(notebookItemId, owner);
        return documents.createNotebook(notebookItemId);
    }

    public DocumentRecord edit(UUID player, UUID notebookItemId, int page, long expectedRevision, String text) {
        requireHolder(notebookItemId, player);
        if (text.length() > 4096) throw new IllegalArgumentException("Page text is too long");
        return documents.edit(pageId(notebookItemId, page), expectedRevision, text);
    }

    public UUID tearOut(UUID player, UUID notebookItemId, int page, int destinationSlot, long tick) {
        return tearOut(player, notebookItemId, page, destinationSlot, -1, tick);
    }

    public UUID tearOut(UUID player, UUID notebookItemId, int page, int destinationSlot,
            long expectedRevision, long tick) {
        requireHolder(notebookItemId, player);
        NotebookState state = documents.notebook(notebookItemId);
        UUID pageId = pageId(notebookItemId, page);
        DocumentRecord originalPage = documents.require(pageId);
        if (expectedRevision >= 0 && originalPage.revision() != expectedRevision) {
            throw new IllegalStateException("Stale document revision");
        }
        NotebookState detachedNotebook = state.tearOut(page);
        DocumentRecord detachedPage = originalPage.detach(player);
        UUID itemId = UUID.randomUUID();
        items.applyAndCreate(java.util.List.of(), java.util.List.of(new ItemCreation(itemId, ItemKind.TORN_PAGE,
            new ItemLocation.Held(player, destinationSlot), 0)), tick,
            () -> documents.commitNotebookTearOut(detachedNotebook, detachedPage, itemId, originalPage.revision()));
        return itemId;
    }

    private UUID pageId(UUID notebookId, int page) {
        if (page < 0 || page >= 20) throw new IllegalArgumentException("Invalid notebook page");
        UUID pageId = documents.notebook(notebookId).pageIds().get(page);
        if (pageId == null) throw new IllegalArgumentException("Page is no longer attached");
        return pageId;
    }

    private void requireHolder(UUID itemId, UUID player) {
        var item = items.require(itemId);
        if (!(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(player)
                || item.kind() != ItemKind.NOTEBOOK) throw new IllegalArgumentException("Player does not hold this notebook");
    }
}
