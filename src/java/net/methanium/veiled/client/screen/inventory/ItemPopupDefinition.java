package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;

import java.util.List;
import net.methanium.veiled.game.items.item.definitions.ItemContainerService.ItemCategory;
import net.methanium.veiled.game.items.item.model.ItemKind;

public record ItemPopupDefinition(ItemKind itemKind, List<PopupCell> cells) {
    private static final java.util.Map<ItemKind, ItemPopupDefinition> DEFINITIONS = createDefinitions();
    public sealed interface PopupCell permits PopupCell.Storage, PopupCell.Action {
        record Storage(int containerSlot, ItemCategory category) implements PopupCell {}
        record Action(String actionId) implements PopupCell {}
    }

    public ItemPopupDefinition {
        cells = List.copyOf(cells);
    }

    public static ItemPopupDefinition forKind(ItemKind kind) {
        return DEFINITIONS.get(kind);
    }

    // Storage popups render the server-accepted page mapping; action popups keep their declared cells.
    public static ItemPopupDefinition forPage(ItemKind kind, List<Integer> containerSlots) {
        ItemPopupDefinition base = kind == null ? null : DEFINITIONS.get(kind);
        if (base == null || base.cells().stream().noneMatch(cell -> cell instanceof PopupCell.Storage)) return base;
        var container = ItemDefinitionRegistry.standard().require(kind).container();
        var slots = containerSlots.stream().map(container::slot).toList();
        if (slots.isEmpty() || slots.contains(null)) return null;
        return new ItemPopupDefinition(kind, slots.stream()
            .<PopupCell>map(slot -> new PopupCell.Storage(slot.index(), slot.category())).toList());
    }

    private static java.util.Map<ItemKind, ItemPopupDefinition> createDefinitions() {
        var registry = ItemDefinitionRegistry.standard();
        var definitions = new java.util.EnumMap<ItemKind, ItemPopupDefinition>(ItemKind.class);
        for (ItemKind kind : ItemKind.values()) {
            var definition = registry.require(kind).popup();
            if (definition == null) continue;
            List<PopupCell> cells = definition.cells().stream().map(cell -> switch (cell) {
                case net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Storage storage ->
                    (PopupCell) new PopupCell.Storage(storage.containerSlot(), storage.category());
                case net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Action action ->
                    new PopupCell.Action(action.actionId());
            }).toList();
            definitions.put(kind, new ItemPopupDefinition(kind, cells));
        }
        return java.util.Map.copyOf(definitions);
    }
}
