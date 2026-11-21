package net.methanium.veiled.game.item;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import net.methanium.veiled.game.items.document.ContractService;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.document.StaleDocumentRevisionException;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import org.junit.jupiter.api.Test;

class ContractServiceTest {
    @Test
    void intendedSecondSignerKeepsOriginalAndFirstSignerGetsLinkedCopy() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        DocumentStore documents = new DocumentStore();
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        var state = documents.createNotebook(notebook.id());
        UUID pageId = state.pageIds().getFirst();
        documents.edit(pageId, 0, "The house belongs to Alice.");
        documents.detach(pageId, alice);
        documents.transform(pageId, DocumentRecord.Kind.CONTRACT, alice, bob);
        var original = items.create(ItemKind.CONTRACT, new ItemLocation.Held(bob, 0), 0, 2);
        documents.attachPhysicalItem(original.id(), pageId);
        var seal = items.create(ItemKind.SEAL, new ItemLocation.Held(bob, 1), 0, 2);
        ContractService contracts = new ContractService(documents, items);

        var result = contracts.finalizeContract(bob, original.id(), seal.id(), 3);

        assertEquals(original.id(), result.originalItemId());
        assertEquals(new ItemLocation.Held(bob, 0), items.require(original.id()).location());
        assertEquals(new ItemLocation.Delivery(alice), items.require(result.copyItemId()).location());
        assertEquals(pageId, documents.documentForItem(original.id()));
        assertEquals(pageId, documents.documentForItem(result.copyItemId()));
        var signed = documents.require(pageId);
        assertEquals("The house belongs to Alice.", signed.text());
        assertEquals(java.util.List.of(alice, bob), signed.signatures());
        assertEquals(new ItemLocation.Consumed(), items.require(seal.id()).location());
        assertThrows(IllegalArgumentException.class,
            () -> contracts.finalizeContract(alice, original.id(), seal.id(), 4));
    }

    @Test
    void stalePreparedSignatureLeavesSealAndCopyUnchanged() {
        var fixture = ItemFixture.create();
        var items = fixture.items();
        var documents = new DocumentStore();
        var recipient = UUID.randomUUID();
        var pageId = documents.createNotebook(UUID.randomUUID()).pageIds().getFirst();
        documents.detach(pageId, fixture.actor());
        var contract = documents.transform(pageId, DocumentRecord.Kind.CONTRACT, fixture.actor(), recipient);
        var seal = items.create(ItemKind.SEAL, new ItemLocation.Held(recipient, 0), 0, 1);
        UUID copyId = UUID.randomUUID();
        var companion = documents.prepareSignatureAndAttach(contract.revision(), contract.sign(recipient), copyId, pageId);
        var transaction = items.beginTransaction();
        transaction.move(seal.id(), new ItemLocation.Consumed());
        transaction.create(new MatchItem(copyId, ItemKind.CONTRACT, fixture.match(),
            new ItemLocation.Delivery(fixture.actor()), 0, 0));

        var signed = documents.sign(pageId, UUID.randomUUID());
        assertThrows(StaleDocumentRevisionException.class, () -> items.commit(transaction, 2, companion));

        assertEquals(signed, documents.require(pageId));
        assertEquals(seal, items.require(seal.id()));
        assertThrows(IllegalArgumentException.class, () -> documents.documentForItem(copyId));
        assertThrows(IllegalArgumentException.class, () -> items.require(copyId));
    }
}
