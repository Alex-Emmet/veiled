package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.game.item.ItemContainerService.ItemCategory;
import net.methanium.veiled.game.item.ItemKind;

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

    private static java.util.Map<ItemKind, ItemPopupDefinition> createDefinitions() {
        var registry = new net.methanium.veiled.game.item.ItemDefinitionRegistry();
        var definitions = new java.util.EnumMap<ItemKind, ItemPopupDefinition>(ItemKind.class);
        for (ItemKind kind : ItemKind.values()) {
            var definition = registry.require(kind).popup();
            if (definition == null) continue;
            List<PopupCell> cells = definition.cells().stream().map(cell -> switch (cell) {
                case net.methanium.veiled.game.item.popup.PopupCellDefinition.Storage storage ->
                    (PopupCell) new PopupCell.Storage(storage.containerSlot(), storage.category());
                case net.methanium.veiled.game.item.popup.PopupCellDefinition.Action action ->
                    new PopupCell.Action(action.actionId());
            }).toList();
            definitions.put(kind, new ItemPopupDefinition(kind, cells));
        }
        return java.util.Map.copyOf(definitions);
    }
}
