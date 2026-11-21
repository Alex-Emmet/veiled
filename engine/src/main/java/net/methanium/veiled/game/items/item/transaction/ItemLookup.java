package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.model.MatchItem;

import java.util.UUID;

@FunctionalInterface
interface ItemLookup {
    MatchItem find(UUID id);
}
