package net.methanium.veiled.server.item;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.item.ItemMutation;
import net.minecraft.server.level.ServerPlayer;

public final class InventoryClickCoordinator {
    private final InventoryProjection projection = new InventoryProjection();

    public void commit(GameSession session, ServerPlayer player, VeiledInventoryMenu menu,
            ProposedInventoryClick proposal) {
        for (var entry : proposal.resultingSlots().entrySet()) {
            if (!net.methanium.veiled.server.VeiledInventoryPolicy.allowedSlot(entry.getKey())) {
                throw new IllegalArgumentException("Inventory destination is restricted");
            }
        }
        session.items().apply(proposal.itemMutations(), player.level().getServer().getTickCount());
        projection.apply(player.getInventory(), menu, session.items(), session.matchId().value(), proposal);
    }
}
