package net.methanium.veiled.game.items.item.popup;

import java.util.List;

public record PopupDefinition(String itemDefinitionId, List<PopupCellDefinition> cells) {
    public PopupDefinition { cells = List.copyOf(cells); }
}
