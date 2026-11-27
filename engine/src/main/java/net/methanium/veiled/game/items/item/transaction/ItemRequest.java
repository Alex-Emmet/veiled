package net.methanium.veiled.game.items.item.transaction;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.item.ItemPopupCommand;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;

public sealed interface ItemRequest {
    record Move(List<ItemMutation.Move> moves) implements ItemRequest { public Move { moves = List.copyOf(moves); } }
    record ContainerBasic(UUID container, int slot, int inventorySlot, UUID carried, long containerRevision, long carriedRevision) implements ItemRequest {}
    record Container(UUID container, int slot, int inventorySlot, UUID carried, long containerRevision, long carriedRevision,
            UUID occupant, long occupantRevision) implements ItemRequest {}
    record Install(UUID camera, UUID attachment, int slot) implements ItemRequest {}
    record Popup(ItemPopupCommand command) implements ItemRequest {}
    record Placement(UUID item, ItemLocation source, ItemLocation destination, long revision) implements ItemRequest {}
    record UseTool(UUID item, long revision) implements ItemRequest {}
    record TearOut(UUID notebook, int page, int slot, long revision) implements ItemRequest {}
}
