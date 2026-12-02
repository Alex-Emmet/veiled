package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.*;

import java.util.List;
import java.util.UUID;

public record ItemOperationResult(Status status, ItemError error, List<UUID> affectedItems) {
    public enum Status { SUCCEEDED, REJECTED }

    public enum ItemError {
        NOT_OWNER,
        STALE_REVISION,
        INVALID_PHASE,
        INCOMPATIBLE_SLOT,
        SLOT_OCCUPIED,
        MISSING_MATERIAL,
        INVENTORY_FULL,
        INVALID_TARGET
    }

    public ItemOperationResult {
        affectedItems = List.copyOf(affectedItems);
        if ((status == Status.SUCCEEDED) != (error == null)) {
            throw new IllegalArgumentException("Result status and error disagree");
        }
    }

    public static ItemOperationResult success(List<UUID> items) {
        return new ItemOperationResult(Status.SUCCEEDED, null, items);
    }

    public static ItemOperationResult rejected(ItemError error) {
        return new ItemOperationResult(Status.REJECTED, error, List.of());
    }
}
