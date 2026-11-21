package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.items.item.model.StaleItemRevisionException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Stages item revisions on the owning store's authoritative thread. */
public final class ItemTransaction {
    private final ItemService owner;
    private final long baseEpoch;
    private final Map<UUID, MatchItem> writes = new HashMap<>();
    private final Set<UUID> created = new HashSet<>();
    private boolean sealed;

    ItemTransaction(ItemService owner, long baseEpoch) {
        this.owner = Objects.requireNonNull(owner);
        this.baseEpoch = baseEpoch;
    }

    public void apply(ItemMutation mutation) {
        checkOpen();
        switch (mutation) {
            case ItemMutation.Move move -> {
                MatchItem original = owner.requireAt(baseEpoch, move.itemId());
                if (move.expectedRevision() >= 0 && original.revision() != move.expectedRevision()) {
                    throw new StaleItemRevisionException(move.itemId());
                }
                move(move.itemId(), move.destination());
            }
            case ItemMutation.ChangeKind change -> changeKind(change.itemId(), change.kind());
            case ItemMutation.SetUses set -> setUses(set.itemId(), set.remainingUses());
        }
    }

    public MatchItem require(UUID id) {
        checkOpen();
        MatchItem staged = writes.get(id);
        return staged != null ? staged : owner.requireAt(baseEpoch, id);
    }

    public void move(UUID id, ItemLocation location) {
        writes.put(id, require(id).withLocation(location));
    }

    public void create(MatchItem item) {
        checkOpen();
        Objects.requireNonNull(item);
        if (writes.containsKey(item.id()) || owner.findAt(baseEpoch, item.id()) != null) {
            throw new IllegalStateException("Item identity already exists: " + item.id());
        }
        writes.put(item.id(), item);
        created.add(item.id());
    }

    public void changeKind(UUID id, ItemKind kind) {
        writes.put(id, require(id).withKind(kind));
    }

    public void setUses(UUID id, int uses) {
        writes.put(id, require(id).withRemainingUses(uses));
    }

    ItemChanges freezeFor(ItemService expectedOwner) {
        if (owner != expectedOwner) throw new IllegalArgumentException("Transaction belongs to another item store");
        checkOpen();
        ItemChanges changes = new ItemChanges(owner, baseEpoch, writes, created);
        sealed = true;
        return changes;
    }

    private void checkOpen() {
        if (sealed) throw new IllegalStateException("Transaction is sealed");
        owner.requireEpoch(baseEpoch);
    }
}
