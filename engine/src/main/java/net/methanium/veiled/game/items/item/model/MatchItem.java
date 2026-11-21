package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.definitions.*;

import net.methanium.veiled.game.items.item.*;

import java.util.UUID;

public record MatchItem(UUID id, String definitionId, ItemKind kind, UUID matchId, ItemLocation location,
        long revision, int remainingUses) {
    public MatchItem(UUID id, ItemKind kind, UUID matchId, ItemLocation location, long revision, int remainingUses) {
        this(id, ItemDefinitionRegistry.standard().require(kind).id(), kind, matchId, location, revision, remainingUses);
    }

    public MatchItem {
        if (id == null || definitionId == null || definitionId.isBlank() || kind == null || matchId == null || location == null) {
            throw new IllegalArgumentException("Item identity fields cannot be null");
        }
        if (ItemDefinitionRegistry.standard().require(definitionId).kind() != kind) {
            throw new IllegalArgumentException("Item definition does not match its kind");
        }
        if (revision < 0 || remainingUses < 0) throw new IllegalArgumentException("Invalid item state");
    }

    public MatchItem withLocation(ItemLocation next) {
        return new MatchItem(id, definitionId, kind, matchId, next, revision + 1, remainingUses);
    }

    public MatchItem withKind(ItemKind next) {
        return new MatchItem(id, ItemDefinitionRegistry.standard().require(next).id(), next, matchId, location, revision + 1, remainingUses);
    }

    public MatchItem withRemainingUses(int uses) {
        return new MatchItem(id, definitionId, kind, matchId, location, revision + 1, uses);
    }

    public MatchItem transform(ItemDefinitionRegistry.ItemDefinition definition) {
        if (definition == null) throw new IllegalArgumentException("Invalid item definition");
        return new MatchItem(id, definition.id(), definition.kind(), matchId, location, revision + 1, remainingUses);
    }
}
