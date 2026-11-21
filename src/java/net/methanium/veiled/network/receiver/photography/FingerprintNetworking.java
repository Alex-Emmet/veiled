package net.methanium.veiled.network.receiver.photography;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.List;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.network.payload.gameplay.feedback.FingerprintResultPayload;

public final class FingerprintNetworking {
    private FingerprintNetworking() {}

    public static boolean investigate(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.entity.Entity target, net.minecraft.world.InteractionHand hand) {
        if (net.methanium.veiled.item.VeiledItems.kind(player.getItemInHand(hand).getItem())
                != ItemKind.FINGERPRINT_POWDER || !(target instanceof net.minecraft.world.entity.item.ItemEntity entity)) return false;
        var manager = net.methanium.veiled.server.ServerRuntime.get(player.level().getServer());
        GameSession session = manager.session();
        if (session == null || !net.methanium.veiled.server.item.physical.MatchPhysicalAccess.mutation(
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
        // The physical adapter has verified world, entity binding and reach, so only it grants ground access.
        var authorization = new net.methanium.veiled.game.items.item.ItemPopupCommand.TargetAuthorization(player.getUUID(),
            session.matchId().value(), targetItem.id(), targetItem.revision(), targetItem.location(),
            net.methanium.veiled.game.items.item.ItemPopupCommand.TargetAuthorization.Route.GROUND);
        var result = session.itemOperations().applyPopup(player.getUUID(), net.methanium.veiled.game.items.item.transaction.ItemRequestIds.create(),
            new net.methanium.veiled.game.items.item.ItemPopupCommand.Inspect(powder.id(), targetItem.id(), targetItem.revision()),
            () -> new net.methanium.veiled.game.items.item.ItemPopupCommand.Context(session.phase(), session.round(),
                session.currentTick(), java.util.Set.of(), null, authorization));
        if (result.status() != net.methanium.veiled.game.items.item.model.ItemOperationResult.Status.SUCCEEDED) return true;
        if (session.items().require(powder.id()).location() instanceof ItemLocation.Consumed) {
            session.host().reconcileMatchInventory(session, player.getUUID());
        }
        var holders = result.affectedItems();
        ServerPlayNetworking.send(player, new FingerprintResultPayload(session.matchId().value(), targetItem.id(), holders));
        player.getInventory().setChanged();
        return true;
    }
}
