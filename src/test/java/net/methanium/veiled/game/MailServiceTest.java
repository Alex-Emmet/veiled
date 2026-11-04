package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.document.DocumentRecord;
import net.methanium.veiled.game.document.DocumentStore;
import net.methanium.veiled.game.document.MailService;
import net.methanium.veiled.game.death.DeathEventId;
import net.methanium.veiled.game.item.ItemCustodyService;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.ItemService;
import org.junit.jupiter.api.Test;

class MailServiceTest {
    @Test
    void aNewWillCanTriggerOnASecondCommittedDeath() {
        UUID matchId = UUID.randomUUID();
        UUID author = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        ItemService items = new ItemService(matchId, new ItemCustodyService());
        DocumentStore documents = new DocumentStore();
        MailService mail = new MailService(documents, items);
        UUID first = registerWill(items, documents, mail, author, recipient, 0);
        var firstDeath = new DeathEventId(matchId, 0);
        mail.onCommittedDeath(firstDeath, author, 3);
        mail.onCommittedDeath(firstDeath, author, 3);
        assertEquals(List.of(first), mail.deliverMorning(3, 4).stream().map(item -> item.id()).toList());

        UUID second = registerWill(items, documents, mail, author, recipient, 1);
        mail.onCommittedDeath(new DeathEventId(matchId, 1), author, 5);
        assertEquals(List.of(second), mail.deliverMorning(5, 6).stream().map(item -> item.id()).toList());
    }

    @Test
    void registeredWillMovesOnlyAfterCommittedDeathAndDeliversOnce() {
        UUID author = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        UUID matchId = UUID.randomUUID();
        ItemService items = new ItemService(matchId, new ItemCustodyService());
        DocumentStore documents = new DocumentStore();
        UUID itemId = items.create(ItemKind.LAST_WILL, new ItemLocation.Held(author, 0), 0, 1).id();
        var page = documents.createNotebook(UUID.randomUUID()).pageIds().getFirst();
        documents.detach(page, author);
        documents.transform(page, DocumentRecord.Kind.LAST_WILL, author, recipient);
        documents.attachPhysicalItem(itemId, page);
        MailService mail = new MailService(documents, items);
        mail.registerWill(author, itemId, recipient, 2);

        assertEquals(List.of(), mail.deliverMorning(2, 3));
        mail.onCommittedDeath(new DeathEventId(matchId, 0), author, 3);
        var delivered = mail.deliverMorning(3, 4);

        assertEquals(itemId, delivered.getFirst().id());
        assertEquals(new ItemLocation.Delivery(recipient), delivered.getFirst().location());
        assertEquals(itemId, mail.deliverMorning(3, 5).getFirst().id());
    }

    private static UUID registerWill(ItemService items, DocumentStore documents, MailService mail,
            UUID author, UUID recipient, int slot) {
        UUID itemId = items.create(ItemKind.LAST_WILL, new ItemLocation.Held(author, slot), 0, 1).id();
        var page = documents.createNotebook(UUID.randomUUID()).pageIds().getFirst();
        documents.detach(page, author);
        documents.transform(page, DocumentRecord.Kind.LAST_WILL, author, recipient);
        documents.attachPhysicalItem(itemId, page);
        mail.registerWill(author, itemId, recipient, 2);
        return itemId;
    }
}
