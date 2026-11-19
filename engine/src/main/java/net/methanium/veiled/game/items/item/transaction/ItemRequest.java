package net.methanium.veiled.game.items.item.transaction;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.session.state.MatchPhase;

public sealed interface ItemRequest {
    record Move(List<ItemMutation.Move> moves) implements ItemRequest { public Move { moves = List.copyOf(moves); } }
    record ContainerBasic(UUID container, int slot, int inventorySlot, UUID carried, long containerRevision, long carriedRevision) implements ItemRequest {}
    record Container(UUID container, int slot, int inventorySlot, UUID carried, long containerRevision, long carriedRevision,
            UUID occupant, long occupantRevision) implements ItemRequest {}
    record Install(UUID camera, UUID attachment, int slot) implements ItemRequest {}
    record Seal(UUID paper, UUID seal, DocumentRecord.Kind kind, UUID recipient) implements ItemRequest {}
    record Sign(UUID contract, UUID seal) implements ItemRequest {}
    record SendLetter(UUID letter, UUID recipient, MatchPhase phase, int day) implements ItemRequest {}
    record Investigate(UUID powder, UUID target) implements ItemRequest {}
    record Retrieve(UUID item, int slot, long revision) implements ItemRequest {}
    record UseTool(UUID item, long revision) implements ItemRequest {}
    record TearOut(UUID notebook, int page, int slot, long revision) implements ItemRequest {}
    record RegisterWill(UUID item, UUID recipient, MatchPhase phase) implements ItemRequest {}
}
