package net.methanium.veiled.server.match;

import net.methanium.veiled.server.connection.*;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Reads shapes without acquiring chunk tickets or generating terrain. */
public final class MinecraftNavigationWorld implements WorldCollisionAdapter {
    private final ServerLevel level;
    private final CollisionContext context;
    private final java.util.Map<BlockPos, List<AABB>> shapes = new java.util.HashMap<>();
    private final java.util.Map<BlockPos, List<AABB>> openDoorShapes = new java.util.HashMap<>();
    private final java.util.function.BiPredicate<BlockPos, Vec3> mayOpen;

    public MinecraftNavigationWorld(ServerLevel level, net.minecraft.server.level.ServerPlayer player) {
        this(level, player, (pos, approach) -> net.methanium.veiled.server.ServerRuntime.get(level.getServer()).matchPortals().mayUseMatchPortal(player, level, pos, approach));
    }

    public MinecraftNavigationWorld(ServerLevel level, net.minecraft.server.level.ServerPlayer player,
            java.util.function.BiPredicate<BlockPos, Vec3> mayOpen) {
        this.level = level;
        this.context = CollisionContext.of(player);
        this.mayOpen = mayOpen;
    }

    @Override
    public boolean loaded(AABB bounds) {
        if (bounds.minY < level.getMinY() || bounds.maxY >= level.getMaxY()) return false;
        for (int x = Math.floorDiv((int) Math.floor(bounds.minX) - 1, 16);
                x <= Math.floorDiv((int) Math.floor(bounds.maxX) + 1, 16); x++) {
            for (int z = Math.floorDiv((int) Math.floor(bounds.minZ) - 1, 16);
                    z <= Math.floorDiv((int) Math.floor(bounds.maxZ) + 1, 16); z++) {
                if (!level.hasChunk(x, z)) return false;
            }
        }
        return level.getWorldBorder().isWithinBounds(bounds);
    }

    @Override
    public List<AABB> collisions(AABB bounds) {
        return collisions(bounds, null, null);
    }

    @Override
    public List<AABB> collisions(AABB bounds, Vec3 from, Vec3 to) {
        if (!loaded(bounds)) return List.of();
        List<AABB> result = new ArrayList<>();
        var portals = MatchPortalStateController.in(level);
        // Neighboring blocks can have collision shapes extending outside their cell, such as fences.
        for (BlockPos pos : BlockPos.betweenClosed((int) Math.floor(bounds.minX) - 1, (int) Math.floor(bounds.minY) - 1,
                (int) Math.floor(bounds.minZ) - 1, (int) Math.floor(bounds.maxX) + 1,
                (int) Math.floor(bounds.maxY) + 1, (int) Math.floor(bounds.maxZ) + 1)) {
            var actual = shapes.computeIfAbsent(pos.immutable(), this::shapesAt);
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand()
                    && !state.getValue(DoorBlock.OPEN)
                    && actual.stream().anyMatch(shape -> shape.intersects(bounds))
                    && (portals == null || !portals.holdsWedge(pos))
                    && (from == null || !net.methanium.veiled.server.connection.PlayerRestrictionHooks.requiresPortalAuthorization(state)
                        || mayOpen.test(pos, openingPosition(pos, from, to)))) {
                // Landing candidates use open geometry; directed edges enforce permission before crossing.
                result.addAll(openDoorShapes.computeIfAbsent(pos.immutable(), key ->
                    state.setValue(DoorBlock.OPEN, true).getCollisionShape(level, key, context).toAabbs().stream()
                        .map(box -> box.move(key)).toList()));
            } else result.addAll(actual);
        }
        return result.stream().filter(shape -> shape.intersects(bounds)).toList();
    }

    private Vec3 openingPosition(BlockPos door, Vec3 from, Vec3 to) {
        // A waypoint can lie in the doorway itself. Open just before entering that cell,
        // on the side this edge approaches from, while still within interaction reach.
        if ((int) Math.floor(from.x) != door.getX() || (int) Math.floor(from.z) != door.getZ()) return from;
        Vec3 direction = new Vec3(to.x - from.x, 0, to.z - from.z).normalize();
        for (double distance = 0.25; distance <= 1.5; distance += 0.25) {
            Vec3 approach = from.subtract(direction.scale(distance));
            if ((int) Math.floor(approach.x) != door.getX() || (int) Math.floor(approach.z) != door.getZ()) return approach;
        }
        return from;
    }

    private List<AABB> shapesAt(BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        // Walking guidance must not send players into fluids or damaging non-solid blocks.
        if (!state.getFluidState().isEmpty() || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.POWDER_SNOW)) {
            return List.of(new AABB(pos));
        }
        return state.getCollisionShape(level, pos, context).toAabbs().stream()
            .map(box -> box.move(pos)).toList();
    }

    @Override
    public boolean safeSupport(AABB bounds) {
        for (BlockPos pos : BlockPos.betweenClosed((int) Math.floor(bounds.minX), (int) Math.floor(bounds.minY),
                (int) Math.floor(bounds.minZ), (int) Math.floor(bounds.maxX), (int) Math.floor(bounds.maxY),
                (int) Math.floor(bounds.maxZ))) {
            BlockState state = level.getBlockState(pos);
            if (!state.getFluidState().isEmpty() || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                    || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CAMPFIRE)
                    || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.POWDER_SNOW)) return false;
        }
        return true;
    }
}
