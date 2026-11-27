package net.methanium.veiled.game.items.document;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.death.model.DeathEventId;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.MatchItem;

public final class MailService {
    @FunctionalInterface
    public interface DeliveryTransfer {
        MatchItem deliver(UUID itemId, ItemLocation destination, long tick);
    }
    private record Delivery(UUID itemId, UUID recipientId) {}
    private final DocumentStore documents;
    private final ItemService items;
    private final DeliveryTransfer deliveryTransfer;
    private final Map<Integer, NavigableMap<UUID, List<Delivery>>> queue = new HashMap<>();
    private final Map<UUID, UUID> registeredWills = new HashMap<>();
    private final Set<DeathEventId> processedDeaths = new HashSet<>();
    private final Set<UUID> triggeredWillItems = new HashSet<>();

    public MailService(DocumentStore documents, ItemService items) {
        this(documents, items, items::moveFromSystem);
    }

    public MailService(DocumentStore documents, ItemService items, DeliveryTransfer deliveryTransfer) {
        this.documents = documents;
        this.items = items;
        this.deliveryTransfer = deliveryTransfer;
    }

    public void sendLetter(UUID sender, UUID itemId, UUID recipient, int deliveryDay, long tick) {
        requireHeld(sender, itemId, ItemKind.LETTER);
        items.transfer(sender, itemId, new ItemLocation.Mail(recipient), tick);
        queueDelivery(deliveryDay, itemId, recipient);
    }

    public UUID willRecipient(UUID itemId) {
        UUID recipient = documents.require(documents.documentForItem(itemId)).recipient();
        if (recipient == null) throw new IllegalArgumentException("Will has no recipient");
        return recipient;
    }

    public void registerWill(UUID author, UUID itemId, UUID recipient, long tick) {
        requireHeld(author, itemId, ItemKind.LAST_WILL);
        UUID documentId = documents.documentForItem(itemId);
        DocumentRecord document = documents.require(documentId);
        if (!author.equals(document.author()) || !recipient.equals(document.recipient())) {
            throw new IllegalArgumentException("Will author or recipient does not match its document");
        }
        if (registeredWills.containsKey(itemId)) throw new IllegalStateException("Will is already registered");
        items.transfer(author, itemId, new ItemLocation.Mail(recipient), tick);
        registeredWills.put(itemId, recipient);
    }

    public void onCommittedDeath(DeathEventId deathId, UUID author, int deliveryDay) {
        if (deathId == null || !processedDeaths.add(deathId)) return;
        for (var entry : registeredWills.entrySet()) {
            if (triggeredWillItems.contains(entry.getKey())) continue;
            UUID documentId = documents.documentForItem(entry.getKey());
            if (!author.equals(documents.require(documentId).author())) continue;
            queueDelivery(deliveryDay, entry.getKey(), entry.getValue());
            triggeredWillItems.add(entry.getKey());
        }
    }

    private void queueDelivery(int day, UUID itemId, UUID recipient) {
        queue.computeIfAbsent(day, ignored -> new TreeMap<>())
            .computeIfAbsent(itemId, ignored -> new ArrayList<>()).add(new Delivery(itemId, recipient));
    }

    public void clear() {
        queue.clear();
        registeredWills.clear();
        triggeredWillItems.clear();
        processedDeaths.clear();
        morningWork.clear();
    }

    private final Map<Integer, MorningDelivery> morningWork = new HashMap<>();

    public MorningDelivery beginMorning(int day, long tick) {
        return morningWork.computeIfAbsent(day, ignored -> new MorningDelivery(day, tick));
    }

    public final class MorningDelivery {
        private final long tick;
        private Iterator<Delivery> due;
        private final Map<UUID, MatchItem> result = new LinkedHashMap<>();
        private Delivery next;
        private List<MatchItem> completed;

        private MorningDelivery(int day, long tick) {
            this.tick = tick;
            var deliveries = queue.remove(day);
            due = deliveries == null ? java.util.Collections.emptyIterator()
                : deliveries.values().stream().flatMap(List::stream).iterator();
        }

        public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
            if (completed != null) return true;
            while (next != null || due.hasNext()) {
                if (!budget.trySpend()) return false;
                if (next == null) next = due.next();
                Delivery delivery = next;
                MatchItem item = items.require(delivery.itemId());
                if (item.location() instanceof ItemLocation.Mail) {
                    item = deliveryTransfer.deliver(item.id(), new ItemLocation.Delivery(delivery.recipientId()), tick);
                }
                if (item.location() instanceof ItemLocation.Delivery) result.putIfAbsent(item.id(), item);
                next = null;
            }
            completed = List.copyOf(result.values());
            due = null;
            result.clear();
            return true;
        }

        public List<MatchItem> completedValue() {
            if (completed == null) throw new IllegalStateException("Morning mail is incomplete");
            return completed;
        }
    }

    public List<MatchItem> deliverMorning(int day, long tick) {
        var work = beginMorning(day, tick);
        work.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(Long.MAX_VALUE));
        return work.completedValue();
    }

    private MatchItem requireHeld(UUID player, UUID itemId, ItemKind kind) {
        MatchItem item = items.require(itemId);
        if (item.kind() != kind || !items.controls(player, itemId)
                || !(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(player)) {
            throw new IllegalArgumentException("Required document is not controlled");
        }
        return item;
    }
}
