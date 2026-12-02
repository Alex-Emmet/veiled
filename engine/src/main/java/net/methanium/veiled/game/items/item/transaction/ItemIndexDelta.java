package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.model.ItemLocation;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

record ItemIndexDelta(Set<ItemLocation> vacated, Map<ItemLocation, UUID> claims,
        Map<UUID, Set<UUID>> containers, Map<UUID, Set<UUID>> holders,
        Set<UUID> removedDeliveries, Set<UUID> addedDeliveries) {
    void apply(Map<ItemLocation, UUID> occupancy, Map<UUID, Set<UUID>> byContainer,
            Map<UUID, Set<UUID>> byHolder, Set<UUID> pendingDeliveries) {
        vacated.forEach(occupancy::remove);
        occupancy.putAll(claims);
        replaceBuckets(byContainer, containers);
        replaceBuckets(byHolder, holders);
        for (UUID id : removedDeliveries) pendingDeliveries.remove(id);
        pendingDeliveries.addAll(addedDeliveries);
    }

    private static void replaceBuckets(Map<UUID, Set<UUID>> index, Map<UUID, Set<UUID>> replacements) {
        replacements.forEach((key, bucket) -> {
            if (bucket.isEmpty()) index.remove(key);
            else index.put(key, bucket);
        });
    }
}
