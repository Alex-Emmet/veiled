package net.methanium.veiled.server.item;

import java.util.List;
import java.util.Map;
import net.methanium.veiled.game.item.ItemMutation;
import net.minecraft.world.item.ItemStack;

public record ProposedInventoryClick(Map<Integer, ItemStack> resultingSlots,
        ItemStack resultingCursor, List<ItemMutation> itemMutations) {
    public ProposedInventoryClick {
        resultingSlots = resultingSlots.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
            Map.Entry::getKey, entry -> entry.getValue().copy()));
        resultingCursor = resultingCursor.copy();
        itemMutations = List.copyOf(itemMutations);
    }
}
