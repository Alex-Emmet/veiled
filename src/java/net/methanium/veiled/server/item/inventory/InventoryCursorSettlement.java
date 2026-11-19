package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

final class InventoryCursorSettlement {
    private final VeiledInventoryMenu menu;
    private final Inventory inventory;
    private final GameSession session;
    private final UUID ownerId;
    private final ItemStackAdapter stackAdapter;

    InventoryCursorSettlement(VeiledInventoryMenu menu, Inventory inventory, GameSession session, UUID ownerId,
            ItemStackAdapter stackAdapter) {
        this.menu = menu;
        this.inventory = inventory;
        this.session = session;
        this.ownerId = ownerId;
        this.stackAdapter = stackAdapter;
    }

    boolean settle(ServerPlayer player, MatchItem item) {
        if (item == null) return true;
        int freeSlot = -1;
        for (int index = 0; index < 9; index++) {
            if (inventory.getItem(index).isEmpty()) { freeSlot = index; break; }
        }
        if (freeSlot < 0 && inventory.getItem(Inventory.SLOT_OFFHAND).isEmpty()) freeSlot = Inventory.SLOT_OFFHAND;
        if (freeSlot >= 0) {
            session.items().apply(java.util.List.of(new ItemMutation.Move(item.id(),
                new ItemLocation.Held(ownerId, freeSlot), item.revision())), session.currentTick());
            inventory.setItem(freeSlot, stackAdapter.create(session.items().require(item.id())));
            menu.setCarried(ItemStack.EMPTY);
            return true;
        }
        GroundItemMaterializer materializer = new GroundItemMaterializer();
        UUID entityId = UUID.randomUUID();
        ItemEntity entity = materializer.create((net.minecraft.server.level.ServerLevel) player.level(), entityId, materializer.dropPosition(player),
            stackAdapter.create(item));
        if (materializer.spawn((net.minecraft.server.level.ServerLevel) player.level(), entity)) {
            try {
                session.items().apply(java.util.List.of(new ItemMutation.Move(item.id(),
                    new ItemLocation.Ground(entityId), item.revision())), session.currentTick());
            } catch (RuntimeException failure) {
                entity.discard();
                throw failure;
            }
            entity.setItem(stackAdapter.create(session.items().require(item.id())));
            menu.setCarried(ItemStack.EMPTY);
            return true;
        } else {
            menu.setCarried(stackAdapter.create(item));
            return false;
        }
    }

}
