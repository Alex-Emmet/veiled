package net.methanium.veiled.game.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentReadService;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import org.junit.jupiter.api.Test;

final class DocumentReadServiceTest {
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final ItemService items = new ItemService(UUID.randomUUID(), new ItemCustodyService());
    private final DocumentStore documents = new DocumentStore();
    private final DocumentReadService reads = new DocumentReadService(items, documents);

    @Test
    void onlyCurrentHolderCanReadTheSnapshotWithoutMutatingIt() {
        var holder = new ItemLocation.Held(alice, 0);
        var item = items.create(ItemKind.TORN_PAGE, holder, 0, 1);
        var page = page();
        documents.detach(page, alice);
        documents.attachPhysicalItem(item.id(), page);
        var expected = documents.require(page);

        var snapshot = assertInstanceOf(DocumentReadService.Snapshot.class, reads.readHeld(alice, item.id()));
        assertEquals(expected.text(), snapshot.text());
        assertEquals(expected.revision(), snapshot.revision());
        assertEquals(DocumentRecord.Kind.TORN_PAGE, snapshot.kind());
        assertEquals(alice, snapshot.author());
        assertEquals(holder, items.require(item.id()).location());
        assertEquals(expected, documents.require(page));
        assertEquals(DocumentReadService.Failure.NOT_HELD, reads.readHeld(bob, item.id()));

        items.transfer(alice, item.id(), new ItemLocation.Held(bob, 0), 2);
        assertEquals(DocumentReadService.Failure.NOT_HELD, reads.readHeld(alice, item.id()));
        assertEquals(snapshot, reads.readHeld(bob, item.id()));
    }

    @Test
    void custodyStatesOtherThanHeldDenyAccess() {
        for (ItemLocation location : List.of(new ItemLocation.Mail(alice), new ItemLocation.Delivery(alice),
                new ItemLocation.Ground(UUID.randomUUID()), new ItemLocation.Consumed(), new ItemLocation.Cursor(alice, 0))) {
            var item = items.create(ItemKind.LETTER, location, 0, 1);
            assertEquals(DocumentReadService.Failure.NOT_HELD, reads.readHeld(alice, item.id()));
        }
    }

    @Test
    void heldItemsNeedAReadOnlyAttachmentOfTheExpectedKind() {
        var item = items.create(ItemKind.LETTER, new ItemLocation.Held(alice, 0), 0, 1);
        var seal = items.create(ItemKind.SEAL, new ItemLocation.Held(alice, 1), 0, 1);
        assertEquals(DocumentReadService.Failure.NOT_A_DOCUMENT, reads.readHeld(alice, seal.id()));
        assertEquals(DocumentReadService.Failure.INVALID_ATTACHMENT, reads.readHeld(alice, item.id()));

        UUID page = page();
        documents.attachPhysicalItem(item.id(), page);
        assertEquals(DocumentReadService.Failure.INVALID_ATTACHMENT, reads.readHeld(alice, item.id()));
        documents.detach(page, alice);
        assertEquals(DocumentReadService.Failure.INVALID_ATTACHMENT, reads.readHeld(alice, item.id()));
    }

    private UUID page() {
        var page = documents.createNotebook(UUID.randomUUID()).pageIds().getFirst();
        documents.edit(page, 0, "Written and saved text");
        return page;
    }
}
