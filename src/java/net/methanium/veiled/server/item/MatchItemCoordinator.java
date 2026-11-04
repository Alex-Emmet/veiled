package net.methanium.veiled.server.item;

import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.MatchItem;
import net.methanium.veiled.server.VeiledInventoryPolicy;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class MatchItemCoordinator {
    private final MinecraftMatchHost host;
    private final ItemStackAdapter stacks = new ItemStackAdapter();

    public MatchItemCoordinator(MinecraftMatchHost host) { this.host = host; }

    public void restorePlayerInventory(GameSession session, UUID playerId) {
        reconcilePlayer(session, playerId);
    }

    public void reconcilePlayer(GameSession session, UUID playerId) {
        ServerPlayer player = host.player(playerId);
        if (player == null) return;
        var inventory = player.getInventory();
        java.util.Set<UUID> seenItems = new java.util.HashSet<>();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty()) continue;
            var identity = stacks.inspect(stack, session.matchId().value(), session.items());
            if (identity.identity() == ItemStackAdapter.StackIdentity.OTHER_ITEM) {
                if (!VeiledInventoryPolicy.allowedSlot(slot)) inventory.setItem(slot, ItemStack.EMPTY);
                continue;
            }
            if (identity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) {
                inventory.setItem(slot, ItemStack.EMPTY);
                continue;
            }
            MatchItem item = identity.item();
            if (!(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(playerId)
                    || held.slot() != slot || !seenItems.add(item.id())) {
                inventory.setItem(slot, ItemStack.EMPTY);
                continue;
            }
            inventory.setItem(slot, stacks.create(item));
        }

        for (MatchItem item : session.items().snapshot().values()) {
            if (!(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(playerId)) continue;
            if (!VeiledInventoryPolicy.allowedSlot(held.slot()) || seenItems.contains(item.id())) continue;
            ItemStack target = inventory.getItem(held.slot());
            if (target.isEmpty()) {
                inventory.setItem(held.slot(), stacks.create(item));
                seenItems.add(item.id());
            }
        }
        inventory.setChanged();
    }
}
