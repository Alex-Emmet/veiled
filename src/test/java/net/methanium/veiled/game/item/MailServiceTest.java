package net.methanium.veiled.game.item;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.document.MailService;
import net.methanium.veiled.game.mechanics.death.model.DeathEventId;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import org.junit.jupiter.api.Test;

class MailServiceTest {
    @Test
    void slicedMailRetainsCommittedTransferWhenCallbackFailsAfterMoving() {
        UUID author = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        ItemService items = new ItemService(UUID.randomUUID(), new ItemCustodyService());
        int[] attempts = {0};
        MailService mail = new MailService(new DocumentStore(), items, (itemId, destination, tick) -> {
            MatchItem moved = items.moveFromSystem(itemId, destination, tick);
            if (++attempts[0] == 1) throw new IllegalStateException("failure after committed transfer");
            return moved;
        });
        for (int slot = 0; slot < 2; slot++) {
            var letter = items.create(ItemKind.LETTER, new ItemLocation.Held(author, slot), 0, 1);
            mail.sendLetter(author, letter.id(), recipient, 2, 1);
        }
        var preparation = mail.beginMorning(2, 10);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () ->
            preparation.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(1)));
        org.junit.jupiter.api.Assertions.assertFalse(preparation.advance(
            new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(1)));
        org.junit.jupiter.api.Assertions.assertTrue(preparation.advance(
            new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(1)));
        assertEquals(2, preparation.completedValue().size());
        assertEquals(2, attempts[0]);
        assertEquals(preparation.completedValue(), mail.deliverMorning(2, 99));
    }

    @Test
    void failedThirdTransferRetainsEarlierLettersAndRetriesOnlyTheRemainder() {
        UUID author = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        ItemService items = new ItemService(UUID.randomUUID(), new ItemCustodyService());
        DocumentStore documents = new DocumentStore();
        int[] attempts = { 0 };
        boolean[] failed = { false };
        MailService mail = new MailService(documents, items, (itemId, destination, tick) -> {
            if (++attempts[0] == 3 && !failed[0]) {
                failed[0] = true;
                throw new IllegalStateException("injected delivery failure");
            }
            return items.moveFromSystem(itemId, destination, tick);
        });
        for (int slot = 0; slot < 3; slot++) {
            UUID letter = items.create(ItemKind.LETTER, new ItemLocation.Held(author, slot), 0, 1).id();
            mail.sendLetter(author, letter, recipient, 2, 1);
        }

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> mail.deliverMorning(2, 3));
        var deliveries = mail.deliverMorning(2, 4);

        assertEquals(3, deliveries.size());
        assertEquals(3, deliveries.stream().map(item -> item.id()).distinct().count());
        assertEquals(4, attempts[0]);
    }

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
        MailService mail = new MailService(documents, items);
        UUID itemId = registerWill(items, documents, mail, author, recipient, 0);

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
