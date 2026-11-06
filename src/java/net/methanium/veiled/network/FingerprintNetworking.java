package net.methanium.veiled.network;

import java.util.List;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.network.payload.gameplay.FingerprintResultPayload;

public final class FingerprintNetworking {
    private FingerprintNetworking() {}

    public static boolean investigate(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.entity.Entity target, net.minecraft.world.InteractionHand hand) {
        if (net.methanium.veiled.item.VeiledItems.kind(player.getItemInHand(hand).getItem())
                != ItemKind.FINGERPRINT_POWDER || !(target instanceof net.minecraft.world.entity.item.ItemEntity entity)) return false;
        var manager = net.methanium.veiled.server.ServerRuntime.get(player.level().getServer());
        GameSession session = manager.session();
        if (session == null || !net.methanium.veiled.server.item.MatchPhysicalAccess.participant(
                manager, session, player)
                || entity.level() != player.level() || entity.distanceToSqr(player) > 64) return true;
        int slot = hand == net.minecraft.world.InteractionHand.MAIN_HAND
            ? player.getInventory().getSelectedSlot() : net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
        var powder = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(player.getItemInHand(hand), session.matchId().value(), session.items());
        var targetItem = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(entity.getItem(), session.matchId().value(), session.items());
        if (powder == null || powder.kind() != ItemKind.FINGERPRINT_POWDER
                || !powder.location().equals(new ItemLocation.Held(player.getUUID(), slot))
                || targetItem == null || !targetItem.location().equals(new ItemLocation.Ground(entity.getUUID()))) return true;
        var result = session.itemOperations().investigate(player.getUUID(), java.util.UUID.randomUUID(), powder.id(),
            targetItem.id(), player.level().getServer().getTickCount());
        if (result.status() != net.methanium.veiled.game.item.ItemOperationResult.Status.SUCCEEDED) return true;
        if (session.items().require(powder.id()).location() instanceof ItemLocation.Consumed) {
            session.host().reconcileMatchInventory(session, player.getUUID());
        }
        var holders = result.affectedItems();
        ServerPlayNetworking.send(player, new FingerprintResultPayload(session.matchId().value(), targetItem.id(), holders));
        player.getInventory().setChanged();
        return true;
    }
}
