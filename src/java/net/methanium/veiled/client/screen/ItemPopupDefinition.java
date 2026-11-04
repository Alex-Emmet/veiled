package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.game.item.ItemContainerService.ItemCategory;
import net.methanium.veiled.game.item.ItemKind;

public record ItemPopupDefinition(ItemKind itemKind, List<PopupCell> cells) {
    public sealed interface PopupCell permits PopupCell.Storage, PopupCell.Action {
        record Storage(int containerSlot, ItemCategory category) implements PopupCell {}
        record Action(String actionId) implements PopupCell {}
    }

    public ItemPopupDefinition {
        cells = List.copyOf(cells);
    }

    public static ItemPopupDefinition forKind(ItemKind kind) {
        if (kind == null) return null;
        var definition = new net.methanium.veiled.game.item.ItemDefinitionRegistry().require(kind).popup();
        if (definition == null) return null;
        List<PopupCell> cells = definition.cells().stream().map(cell -> switch (cell) {
            case net.methanium.veiled.game.item.popup.PopupCellDefinition.Storage storage ->
                (PopupCell) new PopupCell.Storage(storage.containerSlot(), storage.category());
            case net.methanium.veiled.game.item.popup.PopupCellDefinition.Action action ->
                new PopupCell.Action(action.actionId());
        }).toList();
        return new ItemPopupDefinition(kind, cells);
    }
}
