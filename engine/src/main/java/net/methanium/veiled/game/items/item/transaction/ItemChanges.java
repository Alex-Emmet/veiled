package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.model.MatchItem;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

record ItemChanges(ItemService owner, long baseEpoch, Map<UUID, MatchItem> writes, Set<UUID> created) {
    ItemChanges {
        Objects.requireNonNull(owner);
        writes = Map.copyOf(writes);
        created = Set.copyOf(created);
    }
}
