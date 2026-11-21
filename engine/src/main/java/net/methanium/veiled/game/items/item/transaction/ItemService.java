package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.items.item.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Authoritative match item records. Mutations are confined to the match's server thread. */
public final class ItemService {
    private final UUID matchId;
    private final Map<UUID, MatchItem> items = new HashMap<>();
    private final Map<ItemLocation, UUID> occupancy = new HashMap<>();
    private final Map<UUID, Set<UUID>> byHolder = new HashMap<>();
    private final Map<UUID, Set<UUID>> byContainer = new HashMap<>();
    private final Set<UUID> pendingDeliveries = new HashSet<>();
    private final ItemCustodyService custody;
    private final ItemContainerService containers = new ItemContainerService();
    private final ItemDefinitionRegistry definitions = ItemDefinitionRegistry.standard();

    public ItemService(UUID matchId, ItemCustodyService custody) {
        this.matchId = matchId;
        this.custody = custody;
    }

    public MatchItem create(ItemKind kind, ItemLocation location, int remainingUses, long tick) {
        return create(UUID.randomUUID(), kind, location, remainingUses, tick);
    }

    public MatchItem create(UUID id, ItemKind kind, ItemLocation location, int remainingUses, long tick) {
        return createBatch(List.of(new ItemCreation(id, kind, location, remainingUses)), tick).getFirst();
    }

    public MatchItem create(UUID id, String definitionId, ItemLocation location, int remainingUses, long tick) {
        ItemDefinitionRegistry.ItemDefinition definition = definitions.require(definitionId);
        return createBatch(List.of(new ItemCreation(id, definition.id(), definition.kind(), location, remainingUses)), tick)
            .getFirst();
    }

    public List<MatchItem> createBatch(List<ItemCreation> creations, long tick) {
        ItemTransaction transaction = new ItemTransaction(items);
        addCreations(transaction, creations);
        commit(transaction, tick);
        return creations.stream().map(creation -> items.get(creation.id())).toList();
    }

    public MatchItem require(UUID itemId) {
        MatchItem item = items.get(itemId);
        if (item == null) throw new IllegalArgumentException("Unknown item instance");
        return item;
    }

    public boolean controls(UUID actor, UUID itemId) {
        if (actor == null || itemId == null || !items.containsKey(itemId)) return false;
        return actor.equals(effectiveHolder(itemId, items, new HashSet<>()));
    }

    public MatchItem transfer(UUID actor, UUID itemId, ItemLocation destination, long tick) {
        MatchItem item = require(itemId);
        requireActorControls(actor, item);
        return transferValidated(item, destination, tick);
    }

    public MatchItem moveFromSystem(UUID itemId, ItemLocation destination, long tick) {
        return transferValidated(require(itemId), destination, tick);
    }

    /** Applies all changes against one projected state, so swaps never encounter transient occupancy. */
    public void apply(List<? extends ItemMutation> mutations, long tick) {
        ItemTransaction transaction = new ItemTransaction(items);
        mutations.forEach(transaction::apply);
        commit(transaction, tick);
    }

    public List<MatchItem> applyAndCreate(List<? extends ItemMutation> mutations,
            List<ItemCreation> creations, long tick) {
        return applyAndCreate(mutations, creations, tick, () -> {});
    }

    public List<MatchItem> applyAndCreate(List<? extends ItemMutation> mutations,
            List<ItemCreation> creations, long tick, Runnable companionCommit) {
        ItemTransaction transaction = new ItemTransaction(items);
        mutations.forEach(transaction::apply);
        addCreations(transaction, creations);
        commit(transaction, tick, companionCommit);
        return creations.stream().map(creation -> items.get(creation.id())).toList();
    }

    private void addCreations(ItemTransaction transaction, List<ItemCreation> creations) {
        for (ItemCreation creation : creations) {
            transaction.create(new MatchItem(creation.id(), creation.definitionId(), creation.kind(), matchId, creation.location(),
                0, initialUses(creation)));
        }
    }

    // Zero film uses means a fresh roll; zero tool uses stays zero.
    private int initialUses(ItemCreation creation) {
        if (creation.remainingUses() > 0) return creation.remainingUses();
        return switch (creation.kind()) {
            case FILM_BW, FILM_COLOR -> definitions.require(creation.definitionId()).initialUses();
            default -> 0;
        };
    }

    public void commit(ItemTransaction transaction, long tick) {
        commit(transaction, tick, () -> {});
    }

    public void commit(ItemTransaction transaction, long tick, Runnable companionCommit) {
        Map<UUID, MatchItem> before = transaction.original();
        Map<UUID, MatchItem> after = transaction.proposed();
        if (!before.equals(items)) throw new IllegalStateException("Item state changed during transaction");
        validateProjectedState(after);
        ItemReferenceTransitionPolicy.validateReferenceTransitions(definitions, before, after);

        Map<UUID, UUID> oldHolders = calculateEffectiveHolders(before);
        Map<UUID, UUID> newHolders = calculateEffectiveHolders(after);
        Map<UUID, UUID> custodyChanges = new HashMap<>();
        after.keySet().forEach(id -> {
            if (!Objects.equals(oldHolders.get(id), newHolders.get(id))) {
                custodyChanges.put(id, newHolders.get(id));
            }
        });

        companionCommit.run();
        items.clear();
        items.putAll(after);
        rebuildIndexes(after);
        custody.transferredAll(custodyChanges, tick);
    }

    private MatchItem transferValidated(MatchItem item, ItemLocation destination, long tick) {
        UUID itemId = item.id();
        ensureLocationAvailable(destination, itemId);
        ensureCompatibleDestination(item.kind(), destination);
        ensureNoContainmentCycle(itemId, destination);

        MatchItem updated = item.withLocation(destination);
        ItemTransaction transaction = new ItemTransaction(items);
        transaction.move(itemId, destination);
        commit(transaction, tick);
        return updated;
    }

    public MatchItem changeKind(UUID actor, UUID itemId, ItemKind kind) {
        MatchItem item = require(itemId);
        requireActorControls(actor, item);
        MatchItem updated = item.withKind(kind);
        ItemTransaction transaction = new ItemTransaction(items);
        transaction.changeKind(itemId, kind);
        commit(transaction, 0);
        return updated;
    }

    public MatchItem consumeUse(UUID actor, UUID itemId, int uses) {
        if (uses <= 0) throw new IllegalArgumentException("Use count must be positive");
        MatchItem item = require(itemId);
        requireActorControls(actor, item);
        if (item.remainingUses() < uses) throw new IllegalStateException("Insufficient remaining uses");
        MatchItem updated = item.withRemainingUses(item.remainingUses() - uses);
        ItemTransaction transaction = new ItemTransaction(items);
        transaction.setUses(itemId, updated.remainingUses());
        commit(transaction, 0);
        return updated;
    }

    public Map<UUID, MatchItem> snapshot() {
        return Map.copyOf(items);
    }

    public ItemUsageScope usageScope(UUID itemId) { return definitions.require(require(itemId).definitionId()).scope(); }

    private void requireActorControls(UUID actor, MatchItem item) {
        if (definitions.require(item.definitionId()).scope() != ItemUsageScope.MATCH_ITEM)
            throw new IllegalArgumentException("Reference tools do not support gameplay actions");
        if (actor == null || !actor.equals(effectiveHolder(item.location()))) {
            throw new IllegalArgumentException("Actor does not control item");
        }
    }

    private void ensureLocationAvailable(ItemLocation destination, UUID movingItem) {
        if (destination instanceof ItemLocation.Consumed || destination instanceof ItemLocation.Mail
                || destination instanceof ItemLocation.Delivery) return;
        UUID occupant = occupancy.get(destination);
        if (occupant != null && !occupant.equals(movingItem)) throw new IllegalStateException("Item location is occupied");
    }

    private void ensureCompatibleDestination(ItemKind kind, ItemLocation destination) {
        ensureCompatibleDestination(kind, destination, items);
    }

    private void ensureCompatibleDestination(ItemKind kind, ItemLocation destination, Map<UUID, MatchItem> state) {
        if (destination instanceof ItemLocation.Placed && kind != ItemKind.LANTERN) {
            throw new IllegalArgumentException("Only lanterns can be placed in the world");
        }
        if (!(destination instanceof ItemLocation.Contained contained)) return;
        MatchItem parent = state.get(contained.parentItemId());
        if (parent == null) throw new IllegalArgumentException("Missing container item");
        if (!containers.accepts(parent.kind(), contained.slot(), kind)) {
            throw new IllegalArgumentException("Item kind cannot be stored in this container");
        }
    }

    private void validateProjectedState(Map<UUID, MatchItem> projected) {
        Map<ItemLocation, UUID> occupied = new HashMap<>();
        for (MatchItem item : projected.values()) {
            if (!item.matchId().equals(matchId)) throw new IllegalArgumentException("Item belongs to another match");
            ItemLocation location = item.location();
            if (!(location instanceof ItemLocation.Consumed || location instanceof ItemLocation.Mail
                    || location instanceof ItemLocation.Delivery)) {
                UUID previous = occupied.putIfAbsent(location, item.id());
                if (previous != null) throw new IllegalStateException("Duplicate item location: " + location);
            }
            ensureCompatibleDestination(item.kind(), location, projected);
            ensureNoContainmentCycle(item.id(), location, projected);
        }
    }

    private void ensureNoContainmentCycle(UUID itemId, ItemLocation destination, Map<UUID, MatchItem> state) {
        if (!(destination instanceof ItemLocation.Contained contained)) return;
        UUID parent = contained.parentItemId();
        Set<UUID> visited = new HashSet<>();
        while (true) {
            if (itemId.equals(parent)) throw new IllegalArgumentException("Containment cycle");
            if (!visited.add(parent)) throw new IllegalArgumentException("Existing containment cycle");
            MatchItem parentItem = state.get(parent);
            if (parentItem == null) throw new IllegalArgumentException("Missing container item");
            if (parentItem.location() instanceof ItemLocation.Contained ancestor) parent = ancestor.parentItemId();
            else return;
        }
    }

    private Map<UUID, UUID> calculateEffectiveHolders(Map<UUID, MatchItem> state) {
        Map<UUID, UUID> result = new HashMap<>();
        for (UUID id : state.keySet()) result.put(id, effectiveHolder(id, state, new HashSet<>()));
        return result;
    }

    private UUID effectiveHolder(UUID id, Map<UUID, MatchItem> state, Set<UUID> visited) {
        if (!visited.add(id)) throw new IllegalArgumentException("Containment cycle");
        MatchItem item = state.get(id);
        if (item == null) return null;
        if (item.location() instanceof ItemLocation.Held held) return held.playerId();
        if (item.location() instanceof ItemLocation.Cursor cursor) return cursor.playerId();
        if (item.location() instanceof ItemLocation.Contained contained) return effectiveHolder(contained.parentItemId(), state, visited);
        return null;
    }

    private void rebuildIndexes(Map<UUID, MatchItem> state) {
        occupancy.clear();
        byHolder.clear();
        byContainer.clear();
        pendingDeliveries.clear();
        for (MatchItem item : state.values()) {
            ItemLocation location = item.location();
            if (!(location instanceof ItemLocation.Consumed || location instanceof ItemLocation.Mail
                    || location instanceof ItemLocation.Delivery)) occupancy.put(location, item.id());
            UUID holder = effectiveHolder(item.id(), state, new HashSet<>());
            if (holder != null) byHolder.computeIfAbsent(holder, ignored -> new HashSet<>()).add(item.id());
            if (location instanceof ItemLocation.Contained contained) {
                byContainer.computeIfAbsent(contained.parentItemId(), ignored -> new HashSet<>()).add(item.id());
            }
            if (location instanceof ItemLocation.Delivery) pendingDeliveries.add(item.id());
        }
    }

    public Set<UUID> itemsHeldBy(UUID playerId) { return Set.copyOf(byHolder.getOrDefault(playerId, Set.of())); }
    public Set<UUID> itemsIn(UUID containerId) { return Set.copyOf(byContainer.getOrDefault(containerId, Set.of())); }
    public UUID occupant(ItemLocation location) { return occupancy.get(location); }
    public Set<UUID> pendingDeliveries() { return Set.copyOf(pendingDeliveries); }
    public ItemContainerService containers() { return containers; }

    public void requireSlotFree(ItemLocation location) {
        if (location instanceof ItemLocation.Consumed || location instanceof ItemLocation.Mail
                || location instanceof ItemLocation.Delivery) return;
        if (occupancy.containsKey(location)) throw new IllegalStateException("Item location is occupied");
    }

    private void ensureNoContainmentCycle(UUID itemId, ItemLocation destination) {
        if (!(destination instanceof ItemLocation.Contained contained)) return;
        if (itemId.equals(contained.parentItemId())) throw new IllegalArgumentException("Item cannot contain itself");
        UUID parent = contained.parentItemId();
        while (true) {
            MatchItem parentItem = require(parent);
            if (parentItem.location() instanceof ItemLocation.Contained ancestor) {
                parent = ancestor.parentItemId();
                if (itemId.equals(parent)) throw new IllegalArgumentException("Containment cycle");
            } else {
                return;
            }
        }
    }

    private void updateContainedCustody(UUID parentId, UUID previousHolder, UUID nextHolder, long tick) {
        if (java.util.Objects.equals(previousHolder, nextHolder)) return;
        for (MatchItem child : items.values()) {
            if (child.location() instanceof ItemLocation.Contained contained
                    && contained.parentItemId().equals(parentId)) {
                custody.transferred(child.id(), nextHolder, tick);
                updateContainedCustody(child.id(), previousHolder, nextHolder, tick);
            }
        }
    }

    private UUID effectiveHolder(ItemLocation location) {
        if (location instanceof ItemLocation.Held held) return held.playerId();
        if (location instanceof ItemLocation.Cursor cursor) return cursor.playerId();
        if (location instanceof ItemLocation.Contained contained) {
            MatchItem parent = items.get(contained.parentItemId());
            return parent == null ? null : effectiveHolder(parent.location());
        }
        return null;
    }
}
