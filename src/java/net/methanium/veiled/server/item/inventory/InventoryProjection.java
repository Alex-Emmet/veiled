package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.server.item.*;

import java.util.UUID;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

public final class InventoryProjection {
    private final ItemStackAdapter stacks = new ItemStackAdapter();

    public void apply(Inventory inventory, AbstractContainerMenu menu, ItemService items, UUID matchId,
            ProposedInventoryClick proposal) {
        for (var entry : proposal.resultingSlots().entrySet()) {
            inventory.setItem(entry.getKey(), refresh(entry.getValue(), matchId, items));
        }
        menu.setCarried(refresh(proposal.resultingCursor(), matchId, items));
        inventory.setChanged();
        menu.broadcastFullState();
    }

    private ItemStack refresh(ItemStack represented, UUID matchId, ItemService items) {
        if (represented.isEmpty()) return ItemStack.EMPTY;
        var identity = stacks.inspect(represented, matchId, items);
        if (identity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) {
            throw new IllegalArgumentException("Invalid item representation in inventory proposal");
        }
        if (identity.identity() == ItemStackAdapter.StackIdentity.MATCH_ITEM) return stacks.create(identity.item());
        return represented.copy();
    }
}
