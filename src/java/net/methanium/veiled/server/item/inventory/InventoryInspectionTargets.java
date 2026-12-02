package net.methanium.veiled.server.item.inventory;

import java.util.UUID;
import net.methanium.veiled.game.items.item.ItemPopupCommand;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.minecraft.server.level.ServerPlayer;

/** Authorizes an inspection target only through the player's current authoritative inventory menu. */
public final class InventoryInspectionTargets {
    private InventoryInspectionTargets() {}

    public static ItemPopupCommand.TargetAuthorization authorize(ServerPlayer player, GameSession session,
            VeiledInventoryMenu menu, UUID targetId) {
        if (player.containerMenu != menu || targetId == null) return null;
        var adapter = new ItemStackAdapter();
        for (int index = 0; index < menu.slots.size(); index++) {
            var slot = menu.slots.get(index);
            boolean accessible = menu.isAccessibleInventorySlot(index) || menu.isPopupSlot(index);
            if (!accessible || !slot.isActive() || index == menu.popupSourceMenuSlot()) continue;

            var item = adapter.validate(slot.getItem(), session.matchId().value(), session.items());
            if (item == null || !item.id().equals(targetId) || !session.items().controls(player.getUUID(), item.id())) continue;

            boolean located = menu.isPopupSlot(index)
                ? menu.popupCellHolds(index, menu.validatedPopupSource(player), item.location())
                : item.location().equals(new ItemLocation.Held(player.getUUID(), VeiledInventoryMenu.inventorySlot(index)));
            return located ? new ItemPopupCommand.TargetAuthorization(player.getUUID(), session.matchId().value(), item.id(),
                item.revision(), item.location(), ItemPopupCommand.TargetAuthorization.Route.INVENTORY) : null;
        }
        return null;
    }
}
