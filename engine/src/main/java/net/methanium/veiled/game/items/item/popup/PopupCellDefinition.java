package net.methanium.veiled.game.items.item.popup;

import net.methanium.veiled.game.items.item.definitions.ItemContainerService.ItemCategory;

public sealed interface PopupCellDefinition {
    record Storage(int containerSlot, ItemCategory category) implements PopupCellDefinition {}
    record Action(String actionId) implements PopupCellDefinition {}
}
