package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.items.item.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A projected item state. Creating or editing a transaction never changes live items. */
public final class ItemTransaction {
    private final Map<UUID, MatchItem> original;
    private final Map<UUID, MatchItem> proposed;

    public ItemTransaction(Map<UUID, MatchItem> current) {
        original = Map.copyOf(current);
        proposed = new HashMap<>(current);
    }

    public void apply(ItemMutation mutation) {
        switch (mutation) {
            case ItemMutation.Move move -> {
                MatchItem originalItem = original.get(move.itemId());
                if (originalItem == null) throw new IllegalArgumentException("Unknown item: " + move.itemId());
                if (move.expectedRevision() >= 0 && originalItem.revision() != move.expectedRevision()) {
                    throw new StaleItemRevisionException(move.itemId());
                }
                move(move.itemId(), move.destination());
            }
            case ItemMutation.ChangeKind change -> changeKind(change.itemId(), change.kind());
            case ItemMutation.SetUses set -> setUses(set.itemId(), set.remainingUses());
        }
    }

    public void move(UUID id, ItemLocation location) {
        MatchItem item = require(id);
        proposed.put(id, item.withLocation(location));
    }

    public void create(MatchItem item) {
        if (original.containsKey(item.id()) || proposed.putIfAbsent(item.id(), item) != null) {
            throw new IllegalStateException("Item identity already exists: " + item.id());
        }
    }

    public void changeKind(UUID id, ItemKind kind) {
        MatchItem item = require(id);
        proposed.put(id, item.withKind(kind));
    }

    public void setUses(UUID id, int uses) {
        MatchItem item = require(id);
        proposed.put(id, item.withRemainingUses(uses));
    }

    private MatchItem require(UUID id) {
        MatchItem item = proposed.get(id);
        if (item == null) throw new IllegalArgumentException("Unknown item: " + id);
        return item;
    }

    public Map<UUID, MatchItem> original() {
        return original;
    }

    public Map<UUID, MatchItem> proposed() {
        return Map.copyOf(proposed);
    }
}
