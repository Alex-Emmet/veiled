package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.methanium.veiled.map.model.position.PositionRegion;

public final class AcousticTopology {
    private final AcousticGrid grid;
    private final NightRoomIndex nightRooms;
    private final List<BlockPos> roomBorders;
    private final List<PortalDescriptor> portals;
    private final Map<Long, PortalDescriptor> portalsByPos;
    private final PublishedAcousticGeometry publishedGeometry;
    private final net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph navigation;
    private final boolean navigationRequired;
    private final boolean matchTemplateRequired;

    public AcousticTopology(AcousticGrid grid, NightRoomIndex nightRooms,
            List<BlockPos> roomBorders, List<PortalDescriptor> portals) {
        this(grid, nightRooms, roomBorders, portals, () -> {});
    }

    AcousticTopology(AcousticGrid grid, NightRoomIndex nightRooms,
            List<BlockPos> roomBorders, List<PortalDescriptor> portals, Runnable checkpoint) {
        this.grid = Objects.requireNonNull(grid);
        grid.seal();
        this.nightRooms = Objects.requireNonNull(nightRooms);
        this.roomBorders = List.copyOf(roomBorders);
        this.portals = List.copyOf(portals);
        var lookup = new HashMap<Long, PortalDescriptor>();
        for (var portal : portals) {
            checkpoint.run();
            if (lookup.putIfAbsent(portal.position().asLong(), portal) != null)
                throw new IllegalArgumentException("Duplicate acoustic portal at " + portal.position());
        }
        portalsByPos = Map.copyOf(lookup);
        publishedGeometry = new PublishedAcousticGeometry(grid, portals, true, checkpoint);
        navigation = null;
        navigationRequired = false;
        matchTemplateRequired = false;
    }

    private AcousticTopology(AcousticTopology source, net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph navigation, boolean required) {
        grid = source.grid; nightRooms = source.nightRooms; roomBorders = source.roomBorders;
        portals = source.portals; portalsByPos = source.portalsByPos; publishedGeometry = source.publishedGeometry;
        this.navigation = navigation; navigationRequired = required;
        matchTemplateRequired = source.matchTemplateRequired;
    }
    private AcousticTopology(AcousticTopology source) {
        grid = source.grid; nightRooms = source.nightRooms; roomBorders = source.roomBorders;
        portals = source.portals; portalsByPos = source.portalsByPos; publishedGeometry = source.publishedGeometry;
        navigation = source.navigation; navigationRequired = source.navigationRequired; matchTemplateRequired = true;
    }

    /** Runtime edits affect day propagation only. Published night rooms and boundaries remain authoritative. */
    AcousticTopology withRuntimeGeometry(AcousticGrid runtimeGrid, List<PortalDescriptor> runtimePortals) {
        return new AcousticTopology(this, runtimeGrid, runtimePortals);
    }

    private AcousticTopology(AcousticTopology source, AcousticGrid runtimeGrid, List<PortalDescriptor> runtimePortals) {
        grid = runtimeGrid;
        grid.seal();
        nightRooms = source.nightRooms;
        roomBorders = source.roomBorders;
        portals = List.copyOf(runtimePortals);
        var lookup = new HashMap<Long, PortalDescriptor>();
        portals.forEach(portal -> lookup.put(portal.position().asLong(), portal));
        portalsByPos = Map.copyOf(lookup);
        publishedGeometry = source.publishedGeometry;
        navigation = source.navigation;
        navigationRequired = source.navigationRequired;
        matchTemplateRequired = source.matchTemplateRequired;
    }
    public AcousticTopology requiringMatchTemplate() { return new AcousticTopology(this); }
    public boolean requiresMatchTemplate() { return matchTemplateRequired; }
    public AcousticTopology withNavigation(net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph graph) {
        return new AcousticTopology(this, java.util.Objects.requireNonNull(graph), true);
    }
    AcousticTopology requiringNavigation() { return new AcousticTopology(this, navigation, true); }
    public boolean requiresNavigation() { return navigationRequired; }
    public net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph navigation() { return navigation; }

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
