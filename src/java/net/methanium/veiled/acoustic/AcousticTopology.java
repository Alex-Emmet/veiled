package net.methanium.veiled.acoustic;

import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.methanium.veiled.map.PositionRegion;

public final class AcousticTopology {
    private final AcousticGrid grid;
    private final NightRoomIndex nightRooms;
    private final List<BlockPos> roomBorders;
    private final List<PortalDescriptor> portals;
    private final Map<Long, PortalDescriptor> portalsByPos;
    private final PublishedAcousticGeometry publishedGeometry;

    public AcousticTopology(AcousticGrid grid, NightRoomIndex nightRooms,
            List<BlockPos> roomBorders, List<PortalDescriptor> portals) {
        this.grid = Objects.requireNonNull(grid);
        grid.seal();
        this.nightRooms = Objects.requireNonNull(nightRooms);
        this.roomBorders = List.copyOf(roomBorders);
        this.portals = List.copyOf(portals);
        var lookup = new HashMap<Long, PortalDescriptor>();
        for (var portal : portals) {
            if (lookup.putIfAbsent(portal.position().asLong(), portal) != null)
                throw new IllegalArgumentException("Duplicate acoustic portal at " + portal.position());
        }
        portalsByPos = Map.copyOf(lookup);
        publishedGeometry = new PublishedAcousticGeometry(grid, portals);
    }

    public AcousticCellType typeAt(BlockPos pos) { return grid.typeAt(pos); }
    public AcousticGrid grid() { return grid; }
    public NightRoomIndex nightRooms() { return nightRooms; }
    public List<PortalDescriptor> portals() { return portals; }
    public PortalDescriptor portalAt(BlockPos pos) { return portalsByPos.get(pos.asLong()); }
    public PublishedAcousticGeometry publishedGeometry() { return publishedGeometry; }
    public List<BlockPos> roomBorderPositions() { return roomBorders; }
    public AcousticRoomId locateRoom(PositionRegion house) {
        return nightRooms.roomAt(BlockPos.containing(house.x(), house.y(), house.z()));
    }
}
