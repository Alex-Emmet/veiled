package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.definitions.*;

import net.methanium.veiled.game.items.item.*;

import java.util.UUID;

public record ItemCreation(UUID id, String definitionId, ItemKind kind, ItemLocation location, int remainingUses) {
    public ItemCreation(UUID id, ItemKind kind, ItemLocation location, int remainingUses) {
        this(id, ItemDefinitionRegistry.standard().require(kind).id(), kind, location, remainingUses);
    }
    public ItemCreation {
        if (id == null || definitionId == null || definitionId.isBlank() || kind == null || location == null || remainingUses < 0) {
            throw new IllegalArgumentException("Invalid item creation");
        }
        if (ItemDefinitionRegistry.standard().require(definitionId).kind() != kind) {
            throw new IllegalArgumentException("Item definition does not match its kind");
        }
    }
}
