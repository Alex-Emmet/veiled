package net.methanium.veiled.game.items.document;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.transaction.ItemTransaction;

public final class ContractService {
    public record ContractResult(UUID originalItemId, UUID copyItemId, UUID documentId) {}

    private final DocumentStore documents;
    private final ItemService items;

    public ContractService(DocumentStore documents, ItemService items) {
        this.documents = documents;
        this.items = items;
    }

    public ContractResult finalizeContract(UUID signer, UUID contractItemId, UUID sealItemId, long tick) {
        requireHeld(signer, contractItemId, ItemKind.CONTRACT);
        requireHeld(signer, sealItemId, ItemKind.SEAL);
        UUID documentId = documents.documentForItem(contractItemId);
        DocumentRecord contract = documents.require(documentId);
        if (contract.kind() != DocumentRecord.Kind.CONTRACT || contract.recipient() == null
                || !contract.recipient().equals(signer)) {
            throw new IllegalArgumentException("Contract is not addressed to this signer");
        }
        DocumentRecord signed = contract.sign(signer);
        UUID copyId = UUID.randomUUID();
        ItemTransaction transaction = new ItemTransaction(items.snapshot());
        transaction.apply(new ItemMutation.Move(sealItemId, new ItemLocation.Consumed(),
            items.require(sealItemId).revision()));
        transaction.create(new net.methanium.veiled.game.items.item.model.MatchItem(copyId, ItemKind.CONTRACT,
            items.require(contractItemId).matchId(),
            new ItemLocation.Delivery(contract.author(),
                new net.methanium.veiled.game.items.item.model.DeliveryTarget.AtHouse(contract.author())), 0, 0));
        items.commit(transaction, tick, () -> documents.commitSignatureAndAttach(contract.revision(),
            signed, copyId, documentId));
        return new ContractResult(contractItemId, copyId, documentId);
    }

    private void requireHeld(UUID actor, UUID itemId, ItemKind kind) {
        var item = items.require(itemId);
        if (item.kind() != kind || !items.controls(actor, itemId)
                || !(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(actor)) {
            throw new IllegalArgumentException("Required item is not controlled");
        }
    }
}
