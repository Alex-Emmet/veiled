package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class PlayerRoomResolver {
    public AcousticRoomId occupiedRoom(ServerPlayer player, AcousticTopology topology) {
        return occupiedRoom(player.blockPosition(),
            BlockPos.containing(player.position().add(0, AcousticRuntime.nightBodyOffset(player), 0)), topology);
    }

    public AcousticRoomId occupiedRoom(BlockPos feet, BlockPos upper, AcousticTopology topology) {
        var feetRoom = topology.roomAt(feet);
        var upperRoom = topology.roomAt(upper);
        if (feetRoom != null && feetRoom.equals(upperRoom)) return feetRoom;
        if (feetRoom != null && upperRoom == null && topology.typeAt(upper) == AcousticCellType.PORTAL) return feetRoom;
        if (upperRoom != null && feetRoom == null && topology.typeAt(feet) == AcousticCellType.PORTAL) return upperRoom;
        return null;
    }

    public AcousticRoomId occupiedRoom(ServerPlayer player, Vec3 openingPosition, AABB playerBox,
            AcousticTopology topology, DoorSpaceResolver doors) {
        return occupiedRoom(player, openingPosition, playerBox, topology::portalAt, topology::roomAt, doors);
    }

    AcousticRoomId occupiedRoom(ServerPlayer player, Vec3 openingPosition, AABB playerBox,
            java.util.function.Function<BlockPos, net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor> portalAt,
            java.util.function.Function<BlockPos, AcousticRoomId> roomAt, DoorSpaceResolver doors) {
        var feet = roomAtPosition(new Vec3(openingPosition.x, playerBox.minY, openingPosition.z), portalAt, roomAt, doors);
        var upper = roomAtPosition(openingPosition.add(0, AcousticRuntime.nightBodyOffset(player), 0), portalAt, roomAt, doors);
        return feet != null && feet.equals(upper) ? feet : null;
    }

    public AcousticRoomId roomAtPosition(Vec3 position, AcousticTopology topology, DoorSpaceResolver doors) {
        return roomAtPosition(position, topology::portalAt, topology::roomAt, doors);
    }

    private AcousticRoomId roomAtPosition(Vec3 position,
            java.util.function.Function<BlockPos, net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor> portalAt,
            java.util.function.Function<BlockPos, AcousticRoomId> roomAt, DoorSpaceResolver doors) {
        BlockPos cell = BlockPos.containing(position);
        var portal = portalAt.apply(cell);
        if (portal == null || portal.kind() != net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR || portal.decorative())
            return roomAt.apply(cell);
        return doors.roomAt(portal, position);
    }
}
