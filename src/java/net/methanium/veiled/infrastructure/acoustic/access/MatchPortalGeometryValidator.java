package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.Set;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Verifies protected doors in the match clone without modifying their block states. */
public final class MatchPortalGeometryValidator {
    public void validate(ServerLevel level, AcousticTopology topology, Set<AcousticRoomId> houseRooms) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Portal validation requires server thread");
        var connections = new PortalRoomIndex(topology);
        for (var portal : topology.portals()) {
            if (portal.kind() != PortalKind.DOOR || portal.doorHalf() != DoubleBlockHalf.LOWER || portal.decorative()) continue;
            if (connections.rooms(portal.position()).stream().noneMatch(houseRooms::contains)) continue;
            validateDoor(level, topology, portal.position(), portal.referenceFace());
        }
    }

    private static void validateDoor(ServerLevel level, AcousticTopology topology, BlockPos lowerPos, Direction face) {
        BlockPos upperPos = lowerPos.above();
        var upperPortal = topology.portalAt(upperPos);
        if (upperPortal == null || upperPortal.kind() != PortalKind.DOOR
                || upperPortal.doorHalf() != DoubleBlockHalf.UPPER || upperPortal.referenceFace() != face
                || upperPortal.closedPanelFace() != topology.portalAt(lowerPos).closedPanelFace() || upperPortal.decorative())
            throw new IllegalStateException("Invalid published door assembly at " + lowerPos);
        requireChunk(level, lowerPos);
        BlockState lower = level.getBlockState(lowerPos), upper = level.getBlockState(upperPos);
        validatePhysicalPair(lower, upper, lowerPos);
        if (!DoorGeometry.closesBoundaryAxis(lower, face) || !DoorGeometry.closesBoundaryAxis(upper, face))
            throw new IllegalStateException("Runtime door collision axis disagrees with published boundary at " + lowerPos);
        var publishedFace = topology.portalAt(lowerPos).closedPanelFace();
        if (DoorGeometry.closedPanelFace(lower) != publishedFace || DoorGeometry.closedPanelFace(upper) != publishedFace)
            throw new IllegalStateException("Runtime door panel face disagrees with published geometry at " + lowerPos);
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

}
