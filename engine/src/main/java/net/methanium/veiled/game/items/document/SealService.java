package net.methanium.veiled.game.items.document;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;

public final class SealService {
    private final DocumentStore documents;
    private final ItemService items;

    public SealService(DocumentStore documents, ItemService items) {
        this.documents = documents;
        this.items = items;
    }

    public UUID seal(UUID player, UUID paperItem, UUID sealItem, DocumentRecord.Kind kind,
            UUID recipient, long tick) {
        requireHeld(player, paperItem, ItemKind.TORN_PAGE);
        requireHeld(player, sealItem, ItemKind.SEAL);
        if (kind != DocumentRecord.Kind.LETTER && kind != DocumentRecord.Kind.CONTRACT
                && kind != DocumentRecord.Kind.LAST_WILL) throw new IllegalArgumentException("Unsupported sealed document type");
        UUID documentId = documents.documentForItem(paperItem);
        DocumentRecord original = documents.require(documentId);
        DocumentRecord proposed = original.transform(kind, player, recipient);
        var transaction = new net.methanium.veiled.game.items.item.transaction.ItemTransaction(items.snapshot());
        transaction.changeKind(paperItem, toItemKind(kind));
        transaction.move(sealItem, new ItemLocation.Consumed());
        items.commit(transaction, tick, () -> documents.commitTransform(original.revision(), proposed));
        return paperItem;
    }

    private void requireHeld(UUID player, UUID itemId, ItemKind kind) {
        var item = items.require(itemId);
        if (item.kind() != kind || !items.controls(player, itemId)
                || !(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(player)) {
            throw new IllegalArgumentException("Required item is not controlled");
        }
    }

    private static ItemKind toItemKind(DocumentRecord.Kind kind) {
        return switch (kind) {
            case LETTER -> ItemKind.LETTER;
            case CONTRACT -> ItemKind.CONTRACT;
            case LAST_WILL -> ItemKind.LAST_WILL;
            default -> throw new IllegalArgumentException("Unsupported sealed document type");
        };
    }
}
