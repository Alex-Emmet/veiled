package net.methanium.veiled.network.receiver.inventory;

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


import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class LanternNetworking {
    private LanternNetworking() {}

    public static InteractionResult useOnBlock(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            InteractionHand hand, net.minecraft.world.phys.BlockHitResult hit) {
        var manager = ServerRuntime.get(level.getServer());
        var session = manager.session();
        if (session == null || !net.methanium.veiled.server.item.physical.MatchPhysicalAccess.mutation(manager, session, player)) return InteractionResult.PASS;
        var clicked = hit.getBlockPos();
        if (level.getBlockState(clicked).is(net.methanium.veiled.block.VeiledBlocks.LANTERN)) {
            return pickUp(player, level, clicked, session);
        }
        ItemStack stack = player.getItemInHand(hand);
        if (net.methanium.veiled.item.VeiledItems.kind(stack.getItem()) != ItemKind.LANTERN) return InteractionResult.PASS;
        if (!net.methanium.veiled.server.item.physical.MatchPhysicalAccess.duringFreeDay(manager, session, player)) {
            return InteractionResult.FAIL;
        }
        int slot = hand == InteractionHand.MAIN_HAND
            ? player.getInventory().getSelectedSlot() : net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
        var item = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(stack, session.matchId().value(), session.items());
        if (item == null || item.kind() != ItemKind.LANTERN
                || !item.location().equals(new ItemLocation.Held(player.getUUID(), slot))) return InteractionResult.FAIL;
        var destination = hit.getBlockPos().relative(hit.getDirection());
        if (!player.isWithinBlockInteractionRange(clicked, 0.0)
                || !level.getBlockState(destination).canBeReplaced()) return InteractionResult.FAIL;
        var placed = placed(level, destination);
        try {
            var result = session.itemOperations().placeItem(player.getUUID(), net.methanium.veiled.game.items.item.transaction.ItemRequestIds.create(), item.id(),
                (ItemLocation.Placed) placed, session.currentTick());
            if (result.status() != net.methanium.veiled.game.items.item.model.ItemOperationResult.Status.SUCCEEDED) {
                return InteractionResult.FAIL;
            }
        } catch (net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            return InteractionResult.FAIL;
        }
        BlockState lantern = net.methanium.veiled.block.VeiledBlocks.LANTERN.defaultBlockState();
        if (!level.setBlock(destination, lantern, net.minecraft.world.level.block.Block.UPDATE_ALL)) {
            session.items().moveFromSystem(item.id(), new ItemLocation.Held(player.getUUID(), slot),
                session.currentTick());
            return InteractionResult.FAIL;
        }
        session.host().reconcileMatchInventory(session, player.getUUID());
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult pickUp(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            net.minecraft.core.BlockPos position, net.methanium.veiled.game.session.state.GameSession session) {
        if (!net.methanium.veiled.server.item.physical.MatchPhysicalAccess.duringFreeDay(
                ServerRuntime.get(level.getServer()), session, player)) {
            return InteractionResult.FAIL;
        }
        var location = placed(level, position);
        var item = session.items().snapshot().values().stream()
            .filter(candidate -> candidate.kind() == ItemKind.LANTERN && candidate.location().equals(location))
            .findFirst().orElse(null);
        if (item == null) return InteractionResult.FAIL;
        int slot = freeSlot(player, session, player.getUUID());
        if (slot < 0) return InteractionResult.FAIL;
        BlockState state = level.getBlockState(position);
        if (!level.setBlock(position, Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_ALL)) {
            return InteractionResult.FAIL;
        }
        var result = session.itemOperations().retrievePlacedItem(player.getUUID(), net.methanium.veiled.game.items.item.transaction.ItemRequestIds.create(),
            item.id(), slot, item.revision(), session.currentTick());
        if (result.status() != net.methanium.veiled.game.items.item.model.ItemOperationResult.Status.SUCCEEDED) {
            level.setBlock(position, state, net.minecraft.world.level.block.Block.UPDATE_ALL);
            return InteractionResult.FAIL;
        }
        session.host().reconcileMatchInventory(session, player.getUUID());
        return InteractionResult.SUCCESS;
    }

    private static int freeSlot(ServerPlayer player, net.methanium.veiled.game.session.state.GameSession session,
            java.util.UUID playerId) {
        for (int slot = 0; slot < 9; slot++) {
            if (!player.getInventory().getItem(slot).isEmpty()) continue;
            int candidateSlot = slot;
            boolean recorded = session.items().snapshot().values().stream().anyMatch(item ->
                item.location() instanceof ItemLocation.Held held && held.playerId().equals(playerId)
                    && held.slot() == candidateSlot);
            if (!recorded) return slot;
        }
        int offhand = net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
        boolean recorded = session.items().snapshot().values().stream().anyMatch(item ->
            item.location() instanceof ItemLocation.Held held && held.playerId().equals(playerId)
                && held.slot() == offhand);
        return !recorded && player.getInventory().getItem(offhand).isEmpty() ? offhand : -1;
    }

    private static ItemLocation.Placed placed(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        return new ItemLocation.Placed(level.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
    }
}
