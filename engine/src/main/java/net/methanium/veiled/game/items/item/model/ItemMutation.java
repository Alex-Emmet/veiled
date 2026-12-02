package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.*;

import java.util.UUID;

public sealed interface ItemMutation permits ItemMutation.Move, ItemMutation.ChangeKind, ItemMutation.SetUses {
    record Move(UUID itemId, ItemLocation destination, long expectedRevision) implements ItemMutation {
        public Move(UUID itemId, ItemLocation destination) {
            this(itemId, destination, -1);
        }

        public Move {
            if (expectedRevision < -1) throw new IllegalArgumentException("Invalid expected revision");
        }
    }

    record ChangeKind(UUID itemId, ItemKind kind) implements ItemMutation {}

    record SetUses(UUID itemId, int remainingUses) implements ItemMutation {}
}
