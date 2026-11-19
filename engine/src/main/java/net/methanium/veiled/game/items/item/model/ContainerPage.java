package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.*;

import java.util.List;
import java.util.UUID;

public record ContainerPage(UUID containerId, int page, int pageCount, List<SlotView> slots) {
    public record SlotView(int slot, UUID itemId, ItemKind kind, long revision) {}

    public ContainerPage {
        slots = List.copyOf(slots);
        if (containerId == null || page < 0 || pageCount < 1 || page >= pageCount) {
            throw new IllegalArgumentException("Invalid container page");
        }
    }
}
