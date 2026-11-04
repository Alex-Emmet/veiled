package net.methanium.veiled.game.item.popup;

import net.methanium.veiled.game.item.ItemContainerService.ItemCategory;

public sealed interface PopupCellDefinition {
    record Storage(int containerSlot, ItemCategory category) implements PopupCellDefinition {}
    record Action(String actionId) implements PopupCellDefinition {}
}
