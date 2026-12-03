package net.methanium.veiled.network.receiver.inventory;

import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.block.MountedDeviceEntity;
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
import net.methanium.veiled.network.payload.inventory.TuneWavewatcherPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.network.AdmissionDecision;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class PlacedItemNetworking {
    private record BlockWrite(ServerLevel level, BlockPos position, BlockState state) {}

    private static final ThreadLocal<BlockWrite> AUTHORIZED_BLOCK_WRITE = new ThreadLocal<>();

    private PlacedItemNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(TuneWavewatcherPayload.TYPE, TuneWavewatcherPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(TuneWavewatcherPayload.TYPE, (payload, context) -> {
            int steps = payload.steps();
            if (steps == 0 || steps < -TuneWavewatcherPayload.MAX_STEPS || steps > TuneWavewatcherPayload.MAX_STEPS) return;

            var manager = ServerRuntime.get(context.server());
            var player = context.player();
            var devices = manager.audioDevices();
            if (devices != null && MatchPhysicalAccess.duringFreeDay(manager, manager.session(), player)
                    && manager.participantNetwork().tryAdmit(context.server(), player, Traffic.CONTROL) instanceof AdmissionDecision.Admitted) {
                devices.tune(player, payload.item(), payload.revision(), steps);
            }
        });
    }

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
        if (kind == ItemKind.DOOR_WEDGE) {
            if (manager.matchPortals().destinationPending(player)) return InteractionResult.FAIL;
            var actual = verifiedHit(player, hit);
            if (!MatchPhysicalAccess.duringFreeDay(manager, session, player) || portals == null
                    || actual == null) return InteractionResult.FAIL;

            Direction face = portals.wedgeFace(player, actual);
            if (face == null) return InteractionResult.FAIL;
            var location = placed(level, clicked, face);
            var item = MatchAudioDevices.held(player, hand, session, kind);
            if (item == null) return InteractionResult.FAIL;
            var result = move(player, session, item, location, () -> portals.installWedge(player, actual, item.id()));
            if (result == InteractionResult.SUCCESS) MatchAudioDevices.feedback(player, "message.veiled.device.wedge_placed");
            return result;
        }

        if (MatchAudioDevices.isMountable(kind)) {
            if (!MatchPhysicalAccess.duringFreeDay(manager, session, player)) return InteractionResult.FAIL;
            var actual = verifiedHit(player, hit);
            var devices = manager.audioDevices();
            var item = MatchAudioDevices.held(player, hand, session, kind);
            if (actual == null || devices == null || item == null
                    || MatchAudioDevices.isBug(kind) && !devices.canPlant()) return InteractionResult.FAIL;

            var mount = devices.mounts().prepare(item.id(), player.getUUID(), actual);
            if (mount == null) return InteractionResult.FAIL;

            var result = move(player, session, item, mount.location(), () -> devices.mounts().install(mount));
            if (result == InteractionResult.SUCCESS && MatchAudioDevices.isBug(kind)) devices.plant(item, player);
            return result;
        }

        if (clickedState.is(VeiledBlocks.LANTERN)) {
            if (!MatchPhysicalAccess.duringFreeDay(manager, session, player)
                    || verifiedHit(player, hit) == null) return InteractionResult.FAIL;

            ItemLocation.Placed source = placed(level, clicked);
            UUID itemId = session.items().occupant(source);
            var item = itemId == null ? null : session.items().require(itemId);
            if (item == null || item.kind() != ItemKind.LANTERN) return InteractionResult.FAIL;

            return moveToInventory(player, session, item,
                blockChange(level, clicked, clickedState, Blocks.AIR.defaultBlockState()));
        }

        if (kind != ItemKind.LANTERN) return InteractionResult.PASS;
        if (!MatchPhysicalAccess.duringFreeDay(manager, session, player) || verifiedHit(player, hit) == null) {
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

    public static InteractionResult useMounted(ServerPlayer player, InteractionHand hand, MountedDeviceEntity entity,
            Vec3 clicked, boolean playback) {
        var manager = ServerRuntime.get(player.level().getServer());
        var session = manager.session();
        if (!MatchPhysicalAccess.duringFreeDay(manager, session, player)) return InteractionResult.FAIL;
        if (entity.isWedge()) {
            if (playback || manager.matchPortals().destinationPending(player)) return InteractionResult.FAIL;
            return pickupWedge(player, session, entity, clicked);
        }

        var devices = manager.audioDevices();
        if (devices == null || !player.getItemInHand(hand).isEmpty()) return InteractionResult.FAIL;

        var mount = devices.mounts().target(player, entity, clicked);
        if (mount == null || !mount.item().equals(session.items().occupant(mount.location()))) return InteractionResult.FAIL;

        var item = session.items().require(mount.item());
        if (playback || !player.isShiftKeyDown()) {
            return devices.useMounted(player, item, mount, playback) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
        }
        if (item.kind() == ItemKind.PRIVATE_BUG && !mount.owner().equals(player.getUUID())) return InteractionResult.FAIL;

        var result = moveToInventory(player, session, item, () -> devices.mounts().remove(mount));
        if (result == InteractionResult.SUCCESS) devices.remove(item.id());
        return result;
    }

    private static InteractionResult pickupWedge(ServerPlayer player, GameSession session, MountedDeviceEntity entity, Vec3 clicked) {
        var portals = MatchPortalStateController.in(player.level());
        var pickup = portals == null ? null : portals.targetWedge(player, entity, clicked);
        if (pickup == null) return InteractionResult.FAIL;

        var item = session.items().require(pickup.item());
        if (item.kind() != ItemKind.DOOR_WEDGE || !(item.location() instanceof ItemLocation.Placed location)
                || !pickup.item().equals(session.items().occupant(location))) return InteractionResult.FAIL;

        var result = moveToInventory(player, session, item, () -> portals.removeWedge(pickup.door(), item.id()));
        if (result == InteractionResult.SUCCESS) MatchAudioDevices.feedback(player, "message.veiled.device.wedge_removed");
        return result;
    }

    public static boolean permitsBlockChange(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
        if (before == after || !isPlacedBlock(before) && !isPlacedBlock(after)) return true;
        var write = AUTHORIZED_BLOCK_WRITE.get();
        return write != null && write.level() == level && write.position().equals(pos) && write.state() == after;
    }

    public static boolean isPlacedBlock(BlockState state) {
        return state.is(VeiledBlocks.LANTERN) || state.is(VeiledBlocks.BUG) || state.is(VeiledBlocks.DOOR_WEDGE);
    }

    private static BlockHitResult verifiedHit(ServerPlayer player, BlockHitResult hit) {
        if (!player.isWithinBlockInteractionRange(hit.getBlockPos(), 0.0)) return null;
        var eye = player.getEyePosition();
        var delta = hit.getLocation().subtract(eye);
        double reach = player.blockInteractionRange();
        if (!(delta.lengthSqr() <= reach * reach)) return null;
        var actual = player.level().clip(new ClipContext(eye, hit.getLocation().add(delta.normalize().scale(0.01)),
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return actual.getType() == HitResult.Type.BLOCK && actual.getBlockPos().equals(hit.getBlockPos())
            && actual.getDirection() == hit.getDirection() ? actual : null;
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

    private static InteractionResult moveToInventory(ServerPlayer player, GameSession session, MatchItem item,
            PreparedItemWorldChange worldChange) {
        int slot = freeSlot(player, session);
        if (slot < 0) return InteractionResult.FAIL;
        return move(player, session, item, new ItemLocation.Held(player.getUUID(), slot), worldChange);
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
