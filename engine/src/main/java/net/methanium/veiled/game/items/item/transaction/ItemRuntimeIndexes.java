package net.methanium.veiled.game.items.item.transaction;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;

final class ItemRuntimeIndexes {
    private record Due(UUID item, long tick, long sequence) {}

    private final Map<UUID, Due> scheduled = new HashMap<>();
    private final TreeSet<Due> delivery = new TreeSet<>(
        Comparator.comparingLong(Due::tick).thenComparingLong(Due::sequence));
    private long nextSequence;
    private final Set<UUID> groundedLanterns = new HashSet<>();
    private Set<UUID> groundedLanternSnapshot;
    private final LinkedHashSet<UUID> dirtyHolders = new LinkedHashSet<>();

    void changed(Map<UUID, MatchItem> items, Map<UUID, MatchItem> writes, long tick) {
        writes.forEach((id, after) -> update(items.get(id), after, tick));
    }

    void rebuild(Map<UUID, MatchItem> items) {
        scheduled.clear();
        delivery.clear();
        groundedLanterns.clear();
        groundedLanternSnapshot = null;
        items.values().stream().sorted(Comparator.comparing(MatchItem::id)).forEach(item -> update(null, item, 0));
    }

    private void update(MatchItem before, MatchItem after, long tick) {
        if (after.location() instanceof ItemLocation.Delivery) schedule(after.id(), tick);
        else unschedule(after.id());

        var previousHolder = directHolder(before);
        var nextHolder = directHolder(after);
        if (previousHolder != null) dirtyHolders.add(previousHolder);
        if (nextHolder != null) dirtyHolders.add(nextHolder);

        boolean groundLantern = after.kind() == ItemKind.LANTERN && after.location() instanceof ItemLocation.Ground;
        if (groundLantern ? groundedLanterns.add(after.id()) : groundedLanterns.remove(after.id())) {
            groundedLanternSnapshot = null;
        }
    }

    private static UUID directHolder(MatchItem item) {
        return item != null && item.location() instanceof ItemLocation.Held held ? held.playerId() : null;
    }

    void schedule(UUID item, long tick) {
        var next = new Due(item, tick, nextSequence++);
        var previous = scheduled.put(item, next);
        if (previous != null) delivery.remove(previous);
        delivery.add(next);
    }

    private void unschedule(UUID id) {
        var previous = scheduled.remove(id);
        if (previous != null) delivery.remove(previous);
    }

    UUID pollDelivery(long tick) {
        if (delivery.isEmpty() || delivery.first().tick() > tick) return null;
        var due = delivery.pollFirst();
        scheduled.remove(due.item());
        return due.item();
    }

    Set<UUID> groundedLanterns() {
        if (groundedLanternSnapshot == null) groundedLanternSnapshot = Set.copyOf(groundedLanterns);
        return groundedLanternSnapshot;
    }

    UUID pollDirtyHolder() {
        return dirtyHolders.isEmpty() ? null : dirtyHolders.removeFirst();
    }
}
