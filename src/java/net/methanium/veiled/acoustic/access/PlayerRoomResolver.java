package net.methanium.veiled.acoustic.access;

import net.methanium.veiled.acoustic.AcousticCellType;
import net.methanium.veiled.acoustic.AcousticRoomId;
import net.methanium.veiled.acoustic.AcousticRuntime;
import net.methanium.veiled.acoustic.AcousticTopology;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerRoomResolver {
    public AcousticRoomId occupiedRoom(ServerPlayer player, AcousticTopology topology) {
        return occupiedRoom(player.blockPosition(),
            BlockPos.containing(player.position().add(0, AcousticRuntime.nightBodyOffset(player), 0)), topology);
    }

    public AcousticRoomId occupiedRoom(BlockPos feet, BlockPos upper, AcousticTopology topology) {
        var feetRoom = topology.nightRooms().roomAt(feet);
        var upperRoom = topology.nightRooms().roomAt(upper);
        if (feetRoom != null && feetRoom.equals(upperRoom)) return feetRoom;
        if (feetRoom != null && upperRoom == null && topology.typeAt(upper) == AcousticCellType.PORTAL) return feetRoom;
        if (upperRoom != null && feetRoom == null && topology.typeAt(feet) == AcousticCellType.PORTAL) return upperRoom;
        return null;
    }
}
