package net.methanium.veiled.acoustic.access;

import java.util.Set;
import net.methanium.veiled.acoustic.AcousticRoomId;
import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.acoustic.DoorGeometry;
import net.methanium.veiled.acoustic.PortalKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Aligns protected doors in the disposable match world to published acoustic boundaries. */
public final class MatchPortalGeometryPreparer {
    public void normalize(ServerLevel level, AcousticTopology topology, Set<AcousticRoomId> houseRooms) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Portal normalization requires server thread");
        var connections = new PortalRoomIndex(topology);
        for (var portal : topology.portals()) {
            if (portal.kind() != PortalKind.DOOR || portal.doorHalf() != DoubleBlockHalf.LOWER) continue;
            if (connections.rooms(portal.position()).stream().noneMatch(houseRooms::contains)) continue;
            normalizeDoor(level, topology, portal.position(), portal.referenceFace());
        }
    }

    private static void normalizeDoor(ServerLevel level, AcousticTopology topology, BlockPos lowerPos, Direction face) {
        BlockPos upperPos = lowerPos.above();
        var upperPortal = topology.portalAt(upperPos);
        if (upperPortal == null || upperPortal.kind() != PortalKind.DOOR
                || upperPortal.doorHalf() != DoubleBlockHalf.UPPER || upperPortal.referenceFace() != face)
            throw new IllegalStateException("Invalid published door assembly at " + lowerPos);
        requireChunk(level, lowerPos);
        BlockState lower = level.getBlockState(lowerPos), upper = level.getBlockState(upperPos);
        validatePhysicalPair(lower, upper, lowerPos);
        BlockState newLower = DoorGeometry.alignedState(lower, face);
        BlockState newUpper = DoorGeometry.alignedState(upper, face);
        write(level, lowerPos, newLower);
        write(level, upperPos, newUpper);
        verify(level, lowerPos, face);
        verify(level, upperPos, face);
    }

    private static void requireChunk(ServerLevel level, BlockPos pos) {
        if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null)
            throw new IllegalStateException("Entrance chunk is not prepared at " + pos);
    }

    private static void validatePhysicalPair(BlockState lower, BlockState upper, BlockPos position) {
        if (!(lower.getBlock() instanceof DoorBlock) || upper.getBlock() != lower.getBlock()
                || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || upper.getValue(DoorBlock.HALF) != DoubleBlockHalf.UPPER
                || lower.getValue(DoorBlock.FACING) != upper.getValue(DoorBlock.FACING)
                || lower.getValue(DoorBlock.HINGE) != upper.getValue(DoorBlock.HINGE)
                || lower.getValue(DoorBlock.OPEN) != upper.getValue(DoorBlock.OPEN)
                || lower.getValue(DoorBlock.POWERED) != upper.getValue(DoorBlock.POWERED))
            throw new IllegalStateException("Inconsistent runtime door halves at " + position);
    }

    private static void write(ServerLevel level, BlockPos pos, BlockState target) {
        if (level.getBlockState(pos).equals(target)) return;
        boolean changed = level.setBlock(pos, target, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        if (!changed && !level.getBlockState(pos).equals(target)) throw new IllegalStateException("Unable to align runtime door at " + pos);
    }

    private static void verify(ServerLevel level, BlockPos pos, Direction face) {
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof DoorBlock)
                || DoorGeometry.blockedFace(state.setValue(DoorBlock.OPEN, false)) != face)
            throw new IllegalStateException("Door collision does not match published boundary at " + pos);
    }
}
