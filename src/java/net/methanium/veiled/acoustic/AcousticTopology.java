package net.methanium.veiled.acoustic;

import java.util.Map;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.methanium.veiled.map.PositionRegion;

public final class AcousticTopology {
    private final Map<Long, AcousticCellType> cells;
    private final Map<Long, PortalDescriptor> portals;
    private final NightRoomIndex nightRooms;
    private final List<BlockPos> outsideBorders;

    public AcousticTopology(Map<Long, AcousticCellType> cells, Map<Long, PortalDescriptor> portals) {
        this(cells, portals, List.of());
    }

    public AcousticTopology(Map<Long, AcousticCellType> cells, Map<Long, PortalDescriptor> portals, List<BlockPos> outsideBorders) {
        this.cells = Map.copyOf(cells);
        this.portals = Map.copyOf(portals);
        nightRooms = new NightRoomIndex(this.cells);
        this.outsideBorders = outsideBorders.stream().map(BlockPos::immutable).toList();
    }

    public AcousticCellType typeAt(BlockPos pos) { return cells.getOrDefault(pos.asLong(), AcousticCellType.SOLID); }
    public NightRoomIndex nightRooms() { return nightRooms; }
    public List<BlockPos> outsideBorders() { return outsideBorders; }
    public List<PortalDescriptor> portals() { return List.copyOf(portals.values()); }
    public List<BlockPos> roomBorderPositions() {
        return cells.entrySet().stream().filter(entry -> entry.getValue() == AcousticCellType.ROOM_BORDER)
            .map(entry -> BlockPos.of(entry.getKey())).toList();
    }
    public AcousticRoomId locateRoom(PositionRegion house) {
        return nightRooms.roomAt(BlockPos.containing(house.x(), house.y(), house.z()));
    }
}
