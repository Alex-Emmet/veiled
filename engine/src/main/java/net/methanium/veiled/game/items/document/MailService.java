package net.methanium.veiled.game.items.document;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private record Delivery(UUID itemId, UUID recipientId, UUID originId, int day) {}
    private final DocumentStore documents;
    private final ItemService items;
    private final DeliveryTransfer deliveryTransfer;
    private final Map<UUID, List<Delivery>> queue = new HashMap<>();
    private final Map<UUID, UUID> registeredWills = new HashMap<>();
    private final Set<DeathEventId> processedDeaths = new HashSet<>();
    private final Set<UUID> triggeredWillItems = new HashSet<>();
    private final Map<Integer, List<MatchItem>> settledMorning = new HashMap<>();

    public MailService(DocumentStore documents, ItemService items) {
        this(documents, items, items::moveFromSystem);
    }

    public MailService(DocumentStore documents, ItemService items, DeliveryTransfer deliveryTransfer) {
        this.documents = documents;
        this.items = items;
        this.deliveryTransfer = deliveryTransfer;
    }

    public void sendLetter(UUID sender, UUID itemId, UUID recipient, int deliveryDay, long tick) {
        MatchItem item = requireHeld(sender, itemId, ItemKind.LETTER);
        items.transfer(sender, itemId, new ItemLocation.Mail(recipient), tick);
        queue.computeIfAbsent(itemId, ignored -> new ArrayList<>())
            .add(new Delivery(itemId, recipient, sender, deliveryDay));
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
            queue.computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                .add(new Delivery(entry.getKey(), entry.getValue(), author, deliveryDay));
            triggeredWillItems.add(entry.getKey());
        }
    }

    public void clear() {
        queue.clear();
        registeredWills.clear();
        triggeredWillItems.clear();
        processedDeaths.clear();
        settledMorning.clear();
    }

    public List<MatchItem> deliverMorning(int day, long tick) {
        List<MatchItem> result = new ArrayList<>(settledMorning.getOrDefault(day, List.of()));
        for (var entry : queue.entrySet()) {
            List<Delivery> deliveries = entry.getValue();
            for (int i = 0; i < deliveries.size(); i++) {
                Delivery delivery = deliveries.get(i);
                if (delivery.day() != day) continue;
                UUID deliveryItemId = delivery.itemId();
                MatchItem item = items.require(deliveryItemId);
                if (item.location() instanceof ItemLocation.Mail) {
                    item = deliveryTransfer.deliver(item.id(), new ItemLocation.Delivery(delivery.recipientId()), tick);
                }
                if (!(item.location() instanceof ItemLocation.Delivery)) continue;
                if (result.stream().noneMatch(existing -> existing.id().equals(deliveryItemId))) result.add(item);
                deliveries.set(i, new Delivery(delivery.itemId(), delivery.recipientId(), delivery.originId(), -1));
                settledMorning.put(day, List.copyOf(result));
            }
        }
        List<MatchItem> settled = List.copyOf(result);
        settledMorning.put(day, settled);
        return settled;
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
