package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class DoorSpaceResolver {
    private final ServerLevel level;
    private final java.util.function.Function<PortalDescriptor, DoorRoomSides> doorSides;

    public DoorSpaceResolver(ServerLevel level, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology topology) {
        this(level, portal -> DoorRoomSides.resolve(topology,
            portal.doorHalf() == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                ? portal.position().below() : portal.position()));
    }

    DoorSpaceResolver(ServerLevel level, java.util.function.Function<PortalDescriptor, DoorRoomSides> doorSides) {
        this.level = level;
        this.doorSides = doorSides;
    }

    public DoorSide classify(PortalDescriptor portal, AABB playerBox) {
        BlockPos lower = portal.doorHalf() == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
            ? portal.position().below() : portal.position();
        var state = level.getBlockState(lower);
        if (!(state.getBlock() instanceof DoorBlock)) return DoorSide.OVERLAPPING;
        try {
            if (DoorGeometry.closedPanelFace(state) != portal.closedPanelFace()
                    || !DoorGeometry.closesBoundaryAxis(state, portal.referenceFace())) return DoorSide.OVERLAPPING;
        } catch (IllegalArgumentException malformed) { return DoorSide.OVERLAPPING; }
        return classify(playerBox, lower, portal.referenceFace(), DoorGeometry.panelGeometry(state, true).bounds());
    }

    public static DoorSide classify(AABB playerBox, BlockPos doorPos, Direction exterior, AABB localClosedPanel) {
        AABB panel = localClosedPanel.move(doorPos);
        boolean positive = exterior == Direction.EAST || exterior == Direction.SOUTH;
        double playerMin = exterior.getAxis() == Direction.Axis.X ? playerBox.minX : playerBox.minZ;
        double playerMax = exterior.getAxis() == Direction.Axis.X ? playerBox.maxX : playerBox.maxZ;
        double panelMin = exterior.getAxis() == Direction.Axis.X ? panel.minX : panel.minZ;
        double panelMax = exterior.getAxis() == Direction.Axis.X ? panel.maxX : panel.maxZ;
        if (positive) {
            if (playerMax <= panelMin) return DoorSide.INTERIOR;
            if (playerMin >= panelMax) return DoorSide.EXTERIOR;
        } else {
            if (playerMin >= panelMax) return DoorSide.INTERIOR;
            if (playerMax <= panelMin) return DoorSide.EXTERIOR;
        }
        return DoorSide.OVERLAPPING;
    }

    public net.methanium.veiled.spatial.geometry.AcousticRoomId roomAt(PortalDescriptor portal, Vec3 position) {
        var sides = doorSides.apply(portal);
        if (sides == null) return null;
        AABB point = new AABB(position.x, position.y, position.z, position.x, position.y, position.z);
        return switch (classify(portal, point)) {
            case INTERIOR -> sides.interior();
            case EXTERIOR -> sides.exterior();
            case OVERLAPPING -> null;
        };
    }
}
