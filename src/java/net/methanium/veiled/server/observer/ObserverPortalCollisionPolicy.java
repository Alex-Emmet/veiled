package net.methanium.veiled.server.observer;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Shared prediction rule. Only portals already entered may be exited after releasing sneak. */
public final class ObserverPortalCollisionPolicy {
    private ObserverPortalCollisionPolicy() {}
    public static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> EXTRA_PASSABLE =
        net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
            net.methanium.veiled.Veiled.id("observer_passable"));
    private static final WeakHashMap<Entity, PhaseState> phases = new WeakHashMap<>();
    private static final class PhaseState {
        final Level level;
        final Map<BlockPos, VoxelShape> portals = new HashMap<>();
        Vec3 lastPosition;
        PhaseState(Entity entity) { level = entity.level(); lastPosition = entity.position(); }
    }

    public static boolean isPassablePortal(BlockState state) {
        return state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock
            || state.getBlock() instanceof FenceGateBlock || state.is(EXTRA_PASSABLE);
    }

    public static synchronized boolean mayPhase(Entity entity, BlockPos pos, VoxelShape shape) {
        PhaseState state = phases.get(entity);
        if (state != null && (state.level != entity.level() || state.lastPosition.distanceToSqr(entity.position()) > 4)) {
            phases.remove(entity);
            state = null;
        }
        if (state == null) { state = new PhaseState(entity); phases.put(entity, state); }
        state.lastPosition = entity.position();
        var bounds = entity.getBoundingBox().inflate(0.001);
        if (state.portals.containsKey(pos)) state.portals.put(pos.immutable(), shape);
        state.portals.entrySet().removeIf(entry -> entry.getValue().toAabbs().stream()
            .noneMatch(box -> bounds.intersects(box.move(entry.getKey()))));
        if (entity.isShiftKeyDown()) {
            // Collision queries precede movement. Retain the candidate until the next query can see the new bounds.
            state.portals.put(pos.immutable(), shape);
            return true;
        }
        return state.portals.containsKey(pos);
    }

    public static synchronized void clear(Entity entity) { phases.remove(entity); }
}
