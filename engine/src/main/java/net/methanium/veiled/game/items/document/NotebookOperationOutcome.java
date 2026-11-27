package net.methanium.veiled.game.items.document;

import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemOperationResult.ItemError;

public sealed interface NotebookOperationOutcome {
    record Saved(UUID pageId, long revision, String text) implements NotebookOperationOutcome {}
    record TornOut(UUID pageId, long revision, UUID itemId) implements NotebookOperationOutcome {}
    record Rejected(ItemError error) implements NotebookOperationOutcome {}
}
