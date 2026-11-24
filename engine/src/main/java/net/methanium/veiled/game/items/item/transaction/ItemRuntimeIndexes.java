package net.methanium.veiled.game.items.item.transaction;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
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
    private final Map<UUID, TreeSet<UUID>> lanterns = new HashMap<>();
    private Map<UUID, UUID> lanternSnapshot;
    private final LinkedHashSet<UUID> dirtyHolders = new LinkedHashSet<>();

    void changed(Map<UUID, MatchItem> items, Map<UUID, MatchItem> writes, long tick) {
        writes.forEach((id, after) -> update(items.get(id), after, tick));
    }

    void rebuild(Map<UUID, MatchItem> items) {
        scheduled.clear();
        delivery.clear();
        lanterns.clear();
        lanternSnapshot = null;
        items.values().stream().sorted(Comparator.comparing(MatchItem::id)).forEach(item -> update(null, item, 0));
    }

    private void update(MatchItem before, MatchItem after, long tick) {
        if (after.location() instanceof ItemLocation.Delivery) schedule(after.id(), tick);
        else unschedule(after.id());

        var previousHolder = directHolder(before);
        var nextHolder = directHolder(after);
        if (previousHolder != null) dirtyHolders.add(previousHolder);
        if (nextHolder != null) dirtyHolders.add(nextHolder);

        var previousLantern = before != null && before.kind() == ItemKind.LANTERN ? previousHolder : null;
        var nextLantern = after.kind() == ItemKind.LANTERN ? nextHolder : null;
        if (java.util.Objects.equals(previousLantern, nextLantern)) return;
        if (previousLantern != null) {
            var held = lanterns.get(previousLantern);
            held.remove(after.id());
            if (held.isEmpty()) lanterns.remove(previousLantern);
        }
        if (nextLantern != null) lanterns.computeIfAbsent(nextLantern, ignored -> new TreeSet<>()).add(after.id());
        lanternSnapshot = null;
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

    Map<UUID, UUID> lanternHolders() {
        if (lanternSnapshot == null) {
            var members = new HashMap<UUID, UUID>();
            lanterns.forEach((holder, ids) -> members.put(holder, ids.first()));
            lanternSnapshot = Map.copyOf(members);
        }
        return lanternSnapshot;
    }

    UUID pollDirtyHolder() {
        return dirtyHolders.isEmpty() ? null : dirtyHolders.removeFirst();
    }
}
