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
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.audio.MatchAudioDevices;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public final class PlacedItemNetworking {
    private record BlockWrite(ServerLevel level, BlockPos position, BlockState state) {}

    private static final ThreadLocal<BlockWrite> AUTHORIZED_BLOCK_WRITE = new ThreadLocal<>();

    private PlacedItemNetworking() {}

    public static InteractionResult useOnBlock(ServerPlayer player, ServerLevel level,
            InteractionHand hand, BlockHitResult hit) {
        var manager = ServerRuntime.get(level.getServer());
        var session = manager.session();
        if (session == null || !MatchPhysicalAccess.mutation(manager, session, player)) return InteractionResult.PASS;

        BlockPos clicked = hit.getBlockPos();
        BlockState clickedState = level.getBlockState(clicked);
        var stack = player.getItemInHand(hand);
        var kind = VeiledItems.kind(stack.getItem());
        var portals = MatchPortalStateController.in(level);
        boolean wedgeRemoval = portals != null && portals.isWedged(clicked)
            && stack.isEmpty() && player.isShiftKeyDown();
        if (kind == ItemKind.DOOR_WEDGE || wedgeRemoval) {
            if (!MatchPhysicalAccess.duringFreeDay(manager, session, player) || portals == null
                    || !reachable(player, hit)) return InteractionResult.FAIL;

            Direction face = portals.wedgeFace(player, hit);
            if (face == null) return InteractionResult.FAIL;
            var location = placed(level, clicked, face);
            if (wedgeRemoval) {
                UUID itemId = session.items().occupant(location);
                int slot = freeSlot(player, session);
                if (itemId == null || slot < 0) return InteractionResult.FAIL;
                var item = session.items().require(itemId);
                if (item.kind() != ItemKind.DOOR_WEDGE) return InteractionResult.FAIL;
                var result = move(player, session, item, new ItemLocation.Held(player.getUUID(), slot),
                    () -> portals.removeWedge(clicked, itemId));
                if (result == InteractionResult.SUCCESS) MatchAudioDevices.feedback(player, "message.veiled.device.wedge_removed");
                return result;
            }

            var item = MatchAudioDevices.held(player, hand, session, kind);
            if (item == null) return InteractionResult.FAIL;
            var result = move(player, session, item, location, () -> portals.installWedge(player, hit, item.id()));
            if (result == InteractionResult.SUCCESS) MatchAudioDevices.feedback(player, "message.veiled.device.wedge_placed");
            return result;
        }

        if (MatchAudioDevices.isBug(kind) || clickedState.is(VeiledBlocks.BUG)) {
            if (!MatchPhysicalAccess.duringFreeDay(manager, session, player) || !reachable(player, hit))
                return InteractionResult.FAIL;
            var devices = manager.audioDevices();
            return devices == null ? InteractionResult.FAIL : useBug(player, level, hand, hit, session, devices, clickedState);
        }

        if (clickedState.is(VeiledBlocks.LANTERN)) {
            if (!MatchPhysicalAccess.duringFreeDay(manager, session, player)
                    || !reachable(player, hit)) return InteractionResult.FAIL;

            ItemLocation.Placed source = placed(level, clicked);
            UUID itemId = session.items().occupant(source);
            var item = itemId == null ? null : session.items().require(itemId);
            if (item == null || item.kind() != ItemKind.LANTERN) return InteractionResult.FAIL;

            int slot = freeSlot(player, session);
            if (slot < 0) return InteractionResult.FAIL;

            return move(player, session, item, new ItemLocation.Held(player.getUUID(), slot),
                blockChange(level, clicked, clickedState, Blocks.AIR.defaultBlockState()));
        }

        if (kind != ItemKind.LANTERN) return InteractionResult.PASS;
        if (!MatchPhysicalAccess.duringFreeDay(manager, session, player) || !reachable(player, hit)) {
            return InteractionResult.FAIL;
        }

        var item = MatchAudioDevices.held(player, hand, session, kind);
        if (item == null) return InteractionResult.FAIL;

        BlockPos destination = clicked.relative(hit.getDirection());
        BlockState original = level.getBlockState(destination);
        if (!original.canBeReplaced() || original.hasBlockEntity()) return InteractionResult.FAIL;

        return move(player, session, item, placed(level, destination),
            blockChange(level, destination, original, VeiledBlocks.LANTERN.defaultBlockState()));
    }

    private static InteractionResult useBug(ServerPlayer player, ServerLevel level, InteractionHand hand,
            BlockHitResult hit, GameSession session, MatchAudioDevices devices, BlockState clickedState) {
        var clicked = hit.getBlockPos();
        var stack = player.getItemInHand(hand);
        if (clickedState.is(VeiledBlocks.BUG)) {
            if (!stack.isEmpty()) return InteractionResult.FAIL;

            var location = placed(level, clicked, clickedState.getValue(BlockStateProperties.FACING));
            var id = session.items().occupant(location);
            if (id == null) return InteractionResult.FAIL;
            var item = session.items().require(id);
            if (!MatchAudioDevices.isBug(item.kind())) return InteractionResult.FAIL;

            if (!player.isShiftKeyDown()) return devices.toggle(player, id) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
            int slot = freeSlot(player, session);
            if (slot < 0) return InteractionResult.FAIL;

            var result = move(player, session, item, new ItemLocation.Held(player.getUUID(), slot),
                blockChange(level, clicked, clickedState, Blocks.AIR.defaultBlockState()));
            if (result == InteractionResult.SUCCESS) devices.remove(id);
            return result;
        }

        var item = MatchAudioDevices.held(player, hand, session, VeiledItems.kind(stack.getItem()));
        if (item == null || !devices.canPlant()) return InteractionResult.FAIL;

        var face = hit.getDirection();
        var position = clicked.relative(face);
        if (!clickedState.isFaceSturdy(level, clicked, face) || !level.isInWorldBounds(position)
                || level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4) == null)
            return InteractionResult.FAIL;
        var before = level.getBlockState(position);
        if (!before.isAir()) return InteractionResult.FAIL;

        var location = placed(level, position, face);
        var after = VeiledBlocks.BUG.defaultBlockState().setValue(BlockStateProperties.FACING, face);
        var result = move(player, session, item, location, blockChange(level, position, before, after));
        if (result == InteractionResult.SUCCESS) devices.plant(item, player.getUUID(), location);
        return result;
    }

    public static boolean permitsBlockChange(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
        if (before == after || !isPlacedBlock(before) && !isPlacedBlock(after)) return true;
        var write = AUTHORIZED_BLOCK_WRITE.get();
        return write != null && write.level() == level && write.position().equals(pos) && write.state() == after;
    }

    public static boolean isPlacedBlock(BlockState state) {
        return state.is(VeiledBlocks.LANTERN) || state.is(VeiledBlocks.BUG);
    }

    private static boolean reachable(ServerPlayer player, BlockHitResult hit) {
        if (!player.isWithinBlockInteractionRange(hit.getBlockPos(), 0.0)) return false;
        var eye = player.getEyePosition();
        var delta = hit.getLocation().subtract(eye);
        double reach = player.blockInteractionRange();
        if (!(delta.lengthSqr() <= reach * reach)) return false;
        var actual = player.level().clip(new ClipContext(eye, hit.getLocation().add(delta.normalize().scale(0.01)),
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return actual.getType() == HitResult.Type.BLOCK && actual.getBlockPos().equals(hit.getBlockPos())
            && actual.getDirection() == hit.getDirection();
    }

    private static BlockChange blockChange(ServerLevel level, BlockPos position, BlockState before, BlockState after) {
        return new BlockChange(before, after, () -> level.getBlockState(position), state -> {
            var previous = AUTHORIZED_BLOCK_WRITE.get();
            AUTHORIZED_BLOCK_WRITE.set(new BlockWrite(level, position, state));
            try {
                return level.setBlock(position, state, Block.UPDATE_ALL);
            } finally {
                if (previous == null) AUTHORIZED_BLOCK_WRITE.remove();
                else AUTHORIZED_BLOCK_WRITE.set(previous);
            }
        });
    }

    private static InteractionResult move(ServerPlayer player, GameSession session, MatchItem item,
            ItemLocation destination, PreparedItemWorldChange worldChange) {
        var result = session.itemOperations().movePlaced(player.getUUID(), ItemRequestIds.create(), item.id(),
            item.location(), destination, item.revision(), session.currentTick(), worldChange);
        if (result.status() != ItemOperationResult.Status.SUCCEEDED) return InteractionResult.FAIL;

        try {
            session.host().reconcileMatchInventory(session, player.getUUID());
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Placed item inventory reconciliation failed after commit for {}", item.id(), failure);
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
            if (current.get() != before) throw new IllegalStateException("Could not restore the placed item block", failure);
            if (failure != null) Veiled.LOGGER.warn("Placed item block change failed and was restored", failure);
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
        return placed(level, pos, Direction.UP);
    }

    private static ItemLocation.Placed placed(ServerLevel level, BlockPos pos, Direction face) {
        return new ItemLocation.Placed(level.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ(),
            ItemLocation.Face.valueOf(face.name()));
    }
}
