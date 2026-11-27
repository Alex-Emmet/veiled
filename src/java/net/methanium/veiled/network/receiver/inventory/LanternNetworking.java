package net.methanium.veiled.network.receiver.inventory;

import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.block.VeiledBlocks;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemOperationResult;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.items.item.transaction.PreparedItemWorldChange;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class LanternNetworking {
    private LanternNetworking() {}

    public static InteractionResult useOnBlock(ServerPlayer player, ServerLevel level,
            InteractionHand hand, BlockHitResult hit) {
        var manager = ServerRuntime.get(level.getServer());
        var session = manager.session();
        if (session == null || !MatchPhysicalAccess.mutation(manager, session, player)) return InteractionResult.PASS;

        BlockPos clicked = hit.getBlockPos();
        BlockState clickedState = level.getBlockState(clicked);
        if (clickedState.is(VeiledBlocks.LANTERN)) {
            if (!MatchPhysicalAccess.duringFreeDay(manager, session, player)) return InteractionResult.FAIL;

            ItemLocation.Placed source = placed(level, clicked);
            UUID itemId = session.items().occupant(source);
            var item = itemId == null ? null : session.items().require(itemId);
            if (item == null || item.kind() != ItemKind.LANTERN) return InteractionResult.FAIL;

            int slot = freeSlot(player, session);
            if (slot < 0) return InteractionResult.FAIL;

            return move(player, session, item, new ItemLocation.Held(player.getUUID(), slot), level, clicked,
                clickedState, Blocks.AIR.defaultBlockState());
        }

        var stack = player.getItemInHand(hand);
        if (VeiledItems.kind(stack.getItem()) != ItemKind.LANTERN) return InteractionResult.PASS;
        if (!MatchPhysicalAccess.duringFreeDay(manager, session, player)) return InteractionResult.FAIL;

        int slot = hand == InteractionHand.MAIN_HAND ? player.getInventory().getSelectedSlot() : Inventory.SLOT_OFFHAND;
        var item = new ItemStackAdapter().validate(stack, session.matchId().value(), session.items());
        if (item == null || item.kind() != ItemKind.LANTERN
                || !item.location().equals(new ItemLocation.Held(player.getUUID(), slot))) return InteractionResult.FAIL;

        BlockPos destination = clicked.relative(hit.getDirection());
        BlockState original = level.getBlockState(destination);
        if (!player.isWithinBlockInteractionRange(clicked, 0.0) || !original.canBeReplaced()
                || original.hasBlockEntity()) return InteractionResult.FAIL;

        return move(player, session, item, placed(level, destination), level, destination,
            original, VeiledBlocks.LANTERN.defaultBlockState());
    }

    private static InteractionResult move(ServerPlayer player, GameSession session, MatchItem item,
            ItemLocation destination, ServerLevel level, BlockPos position, BlockState before, BlockState after) {
        var block = new BlockChange(before, after, () -> level.getBlockState(position),
            state -> level.setBlock(position, state, Block.UPDATE_ALL));
        var result = session.itemOperations().moveLantern(player.getUUID(), ItemRequestIds.create(), item.id(),
            item.location(), destination, item.revision(), session.currentTick(), block);
        if (result.status() != ItemOperationResult.Status.SUCCEEDED) return InteractionResult.FAIL;

        try {
            session.host().reconcileMatchInventory(session, player.getUUID());
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Lantern inventory reconciliation failed after commit for {}", item.id(), failure);
        }
        return InteractionResult.SUCCESS;
    }

    record BlockChange(BlockState before, BlockState after, Supplier<BlockState> current,
            Predicate<BlockState> set) implements PreparedItemWorldChange {
        @Override
        public boolean apply() {
            if (current.get() != before) return false;

            RuntimeException failure = null;
            try {
                if (set.test(after) && current.get() == after) return true;
            } catch (RuntimeException rejected) {
                failure = rejected;
            }

            try {
                if (current.get() != before) set.test(before);
            } catch (RuntimeException restoration) {
                if (failure == null) failure = restoration;
                else if (failure != restoration) failure.addSuppressed(restoration);
            }
            if (current.get() != before) throw new IllegalStateException("Could not restore the lantern block", failure);
            if (failure != null) Veiled.LOGGER.warn("Lantern block change failed and was restored", failure);
            return false;
        }
    }

    private static int freeSlot(ServerPlayer player, GameSession session) {
        UUID playerId = player.getUUID();
        for (int slot = 0; slot < 9; slot++) {
            if (player.getInventory().getItem(slot).isEmpty()
                    && session.items().occupant(new ItemLocation.Held(playerId, slot)) == null) {
                return slot;
            }
        }

        return player.getInventory().getItem(Inventory.SLOT_OFFHAND).isEmpty()
            && session.items().occupant(new ItemLocation.Held(playerId, Inventory.SLOT_OFFHAND)) == null
            ? Inventory.SLOT_OFFHAND : -1;
    }

    private static ItemLocation.Placed placed(ServerLevel level, BlockPos pos) {
        return new ItemLocation.Placed(level.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
    }
}
