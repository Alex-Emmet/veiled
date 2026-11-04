package net.methanium.veiled.server.item;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.MatchItem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

public final class WorldItemPersistence {
    private WorldItemPersistence() {}

    public static void dropped(ServerPlayer player, ItemStack stack, ItemEntity entity) {
        GameSession session = net.methanium.veiled.server.ServerRuntime.get(player.level().getServer()).session();
        if (session == null || entity == null) return;
        MatchItem matchItem = new ItemStackAdapter().validate(stack, session.matchId().value(), session.items());
        if (matchItem == null || !(matchItem.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(player.getUUID())) return;
        entity.setUnlimitedLifetime();
        session.items().moveFromSystem(matchItem.id(), new ItemLocation.Ground(entity.getUUID()), player.level().getServer().getTickCount());
    }

    public static void pickup(ItemEntity entity, ServerPlayer player, String itemInstance) {
        GameSession session = net.methanium.veiled.server.ServerRuntime.get(player.level().getServer()).session();
        if (session == null || itemInstance == null) return;
        final java.util.UUID itemId;
        try {
            itemId = java.util.UUID.fromString(itemInstance);
        } catch (IllegalArgumentException invalidId) {
            return;
        }
        MatchItem item;
        try {
            item = session.items().require(itemId);
        } catch (IllegalArgumentException missing) {
            return;
        }
        if (!item.matchId().equals(session.matchId().value())
                || item.kind() != net.methanium.veiled.item.VeiledItems.kind(entity.getItem().getItem())
                || !item.location().equals(new ItemLocation.Ground(entity.getUUID()))) return;
        var inventory = player.getInventory();
        int slot = -1;
        for (int candidate = 0; candidate < 9; candidate++) {
            if (inventory.getItem(candidate).isEmpty()) { slot = candidate; break; }
        }
        if (slot < 0 && inventory.getItem(net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND).isEmpty()) {
            slot = net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
        }
        if (slot < 0) return;
        MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Held(player.getUUID(), slot),
            player.level().getServer().getTickCount());
        inventory.setItem(slot, new ItemStackAdapter().create(moved));
        inventory.setChanged();
        entity.discard();
    }
}
