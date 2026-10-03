package net.methanium.veiled.acoustic;

import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.methanium.veiled.map.PositionRegion;

public final class AcousticTopology {
    private final AcousticGrid grid;
    private final NightRoomIndex nightRooms;
    private final List<BlockPos> roomBorders;
    private final List<PortalDescriptor> portals;

    public AcousticTopology(AcousticGrid grid, NightRoomIndex nightRooms,
            List<BlockPos> roomBorders, List<PortalDescriptor> portals) {
        this.grid = Objects.requireNonNull(grid);
        grid.seal();
        this.nightRooms = Objects.requireNonNull(nightRooms);
        this.roomBorders = List.copyOf(roomBorders);
        this.portals = List.copyOf(portals);
    }

    public AcousticCellType typeAt(BlockPos pos) { return grid.typeAt(pos); }
    public AcousticGrid grid() { return grid; }
    public NightRoomIndex nightRooms() { return nightRooms; }
    public List<PortalDescriptor> portals() { return portals; }
    public List<BlockPos> roomBorderPositions() { return roomBorders; }
    public AcousticRoomId locateRoom(PositionRegion house) {
        return nightRooms.roomAt(BlockPos.containing(house.x(), house.y(), house.z()));
    }
}
