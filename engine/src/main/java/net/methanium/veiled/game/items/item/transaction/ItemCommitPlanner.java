package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.definitions.ItemContainerService;
import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry;
import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry.Interaction;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

final class ItemCommitPlanner {
    enum Work { RECORD_READ, ANCESTRY_EDGE, INDEX_BUCKET }

    private static final Consumer<Work> UNCOUNTED = ignored -> {};

    private final ItemService store;
    private final Consumer<Work> count;

    ItemCommitPlanner(ItemService store) {
        this(store, UNCOUNTED);
    }

    ItemCommitPlanner(ItemService store, Consumer<Work> count) {
        this.store = store;
        this.count = count;
    }

    PreparedItemCommit prepare(ItemChanges changes, long tick, PreparedItemCompanion companion,
            UUID matchId, ItemCustodyService custody, boolean worldChange) {
        Map<UUID, MatchItem> writes = changes.writes();
        ItemLookup before = id -> {
            count.accept(Work.RECORD_READ);
            return changes.owner().findAt(changes.baseEpoch(), id);
        };
        ItemLookup after = id -> {
            count.accept(Work.RECORD_READ);
            MatchItem staged = writes.get(id);
            return staged == null ? changes.owner().findAt(changes.baseEpoch(), id) : staged;
        };

        Set<ItemLocation> vacated = new HashSet<>();
        Map<ItemLocation, UUID> claims = new HashMap<>();
        Map<UUID, Set<UUID>> containerBuckets = new HashMap<>();
        Set<UUID> removedDeliveries = new HashSet<>();
        Set<UUID> addedDeliveries = new HashSet<>();

        for (MatchItem next : writes.values()) {
            UUID id = next.id();
            MatchItem previous = changes.created().contains(id) ? null : before.find(id);
            if (!next.matchId().equals(matchId)) throw new IllegalArgumentException("Item belongs to another match");
            ItemReferenceTransitionPolicy.validate(ItemDefinitionRegistry.standard(), previous, next);

            ItemLocation oldLocation = previous == null ? null : previous.location();
            ItemLocation location = next.location();
            if (oldLocation instanceof ItemLocation.Placed && !previous.definitionId().equals(next.definitionId())) {
                throw new IllegalArgumentException("A placed item's definition cannot change");
            }
            if (previous != null && (oldLocation instanceof ItemLocation.Placed || location instanceof ItemLocation.Placed)
                    && !oldLocation.equals(location) && !worldChange) {
                throw new IllegalArgumentException("Placement custody requires a prepared world change");
            }
            if (oldLocation != null && exclusive(oldLocation)) vacated.add(oldLocation);
            if (exclusive(location)) claim(id, location, writes, claims);

            UUID oldParent = parentOf(oldLocation);
            UUID parent = parentOf(location);
            changeMembership(containerBuckets, store::containerBucket, id, oldParent, parent);
            boolean wasDelivery = oldLocation instanceof ItemLocation.Delivery;
            boolean isDelivery = location instanceof ItemLocation.Delivery;
            if (wasDelivery && !isDelivery) removedDeliveries.add(id);
            if (!wasDelivery && isDelivery) addedDeliveries.add(id);
        }

        var oldHolders = new EffectiveHolders(before, count);
        var newHolders = new EffectiveHolders(after, count);
        Map<UUID, Set<UUID>> holderBuckets = new HashMap<>();
        List<HolderChange> holderChanges = new ArrayList<>();
        for (UUID id : affectedItems(writes.keySet(), containerBuckets)) {
            UUID nextHolder = newHolders.resolve(id);
            validateDestination(after.find(id), after, store.containers());
            UUID oldHolder = changes.created().contains(id) ? null : oldHolders.resolve(id);
            if (!Objects.equals(oldHolder, nextHolder)) {
                holderChanges.add(new HolderChange(id, oldHolder, nextHolder));
                changeMembership(holderBuckets, store::holderBucket, id, oldHolder, nextHolder);
            }
        }

        var indexes = new ItemIndexDelta(vacated, claims, containerBuckets, holderBuckets, removedDeliveries, addedDeliveries);
        return new PreparedItemCommit(changes, indexes, custody.prepare(holderChanges, tick), companion);
    }

    static boolean exclusive(ItemLocation location) {
        return !(location instanceof ItemLocation.Consumed || location instanceof ItemLocation.Mail
            || location instanceof ItemLocation.Delivery);
    }

    private void claim(UUID id, ItemLocation location, Map<UUID, MatchItem> writes, Map<ItemLocation, UUID> claims) {
        if (claims.putIfAbsent(location, id) != null) {
            throw new IllegalStateException("Duplicate projected item location: " + location);
        }
        UUID existing = store.occupant(location);
        if (existing != null && !writes.containsKey(existing)) {
            throw new IllegalStateException("Destination is occupied by an unchanged item");
        }
    }

    private Set<UUID> affectedItems(Set<UUID> writes, Map<UUID, Set<UUID>> projectedChildren) {
        Set<UUID> affected = new HashSet<>();
        var pending = new ArrayDeque<>(writes);
        while (!pending.isEmpty()) {
            UUID id = pending.removeFirst();
            if (!affected.add(id)) continue;
            pending.addAll(store.containerBucket(id));
            pending.addAll(projectedChildren.getOrDefault(id, Set.of()));
        }
        return affected;
    }

    private void changeMembership(Map<UUID, Set<UUID>> replacements, Function<UUID, Set<UUID>> current,
            UUID itemId, UUID oldKey, UUID newKey) {
        if (Objects.equals(oldKey, newKey)) return;

        if (oldKey != null) replacement(replacements, current, oldKey).remove(itemId);
        if (newKey != null) replacement(replacements, current, newKey).add(itemId);
    }

    private Set<UUID> replacement(Map<UUID, Set<UUID>> replacements, Function<UUID, Set<UUID>> current, UUID key) {
        return replacements.computeIfAbsent(key, id -> {
            count.accept(Work.INDEX_BUCKET);
            return new HashSet<>(current.apply(id));
        });
    }

    static UUID parentOf(ItemLocation location) {
        return location instanceof ItemLocation.Contained contained ? contained.parentItemId() : null;
    }

    static void validateDestination(MatchItem item, ItemLookup lookup, ItemContainerService containers) {
        if (item.location() instanceof ItemLocation.Placed
                && !ItemDefinitionRegistry.standard().require(item.definitionId()).interactions().contains(Interaction.PLACE)) {
            throw new IllegalArgumentException("Item definition does not support placement");
        }
        if (item.location() instanceof ItemLocation.Contained contained) {
            MatchItem parent = lookup.find(contained.parentItemId());
            if (parent == null) throw new IllegalArgumentException("Missing container item");
            if (!containers.accepts(parent.kind(), contained.slot(), item.kind())) {
                throw new IllegalArgumentException("Item kind cannot be stored in this container");
            }
        }
    }

    static final class EffectiveHolders {
        private final ItemLookup lookup;
        private final Consumer<Work> count;
        private final Map<UUID, UUID> resolved = new HashMap<>();

        EffectiveHolders(ItemLookup lookup) {
            this(lookup, UNCOUNTED);
        }

        private EffectiveHolders(ItemLookup lookup, Consumer<Work> count) {
            this.lookup = lookup;
            this.count = count;
        }

        UUID resolve(UUID id) {
            if (resolved.containsKey(id)) return resolved.get(id);

            Set<UUID> path = new HashSet<>();
            UUID current = id;
            while (!resolved.containsKey(current)) {
                if (!path.add(current)) throw new IllegalArgumentException("Containment cycle");
                MatchItem item = lookup.find(current);
                if (item == null) throw new IllegalArgumentException("Missing container item");

                UUID parent = parentOf(item.location());
                if (parent == null) {
                    resolved.put(current, switch (item.location()) {
                        case ItemLocation.Held held -> held.playerId();
                        case ItemLocation.Cursor cursor -> cursor.playerId();
                        default -> null;
                    });
                    break;
                }
                count.accept(Work.ANCESTRY_EDGE);
                current = parent;
            }
            UUID holder = resolved.get(current);
            for (UUID ancestor : path) resolved.put(ancestor, holder);
            return holder;
        }
    }
}
