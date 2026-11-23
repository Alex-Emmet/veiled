package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.storage.StagedNavigationArtifact;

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
    private final NavigationGraph navigation;
    private final StagedNavigationArtifact stagedNavigation;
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
        stagedNavigation = null;
        navigationRequired = false;
        matchTemplateRequired = false;
    }

    private AcousticTopology(AcousticTopology source, NavigationGraph navigation, StagedNavigationArtifact stagedNavigation,
            boolean navigationRequired, boolean matchTemplateRequired) {
        grid = source.grid; nightRooms = source.nightRooms; roomBorders = source.roomBorders;
        portals = source.portals; portalsByPos = source.portalsByPos; publishedGeometry = source.publishedGeometry;
        this.navigation = navigation;
        this.stagedNavigation = stagedNavigation;
        this.navigationRequired = navigationRequired;
        this.matchTemplateRequired = matchTemplateRequired;
    }

    public AcousticTopology requiringMatchTemplate() {
        return new AcousticTopology(this, navigation, stagedNavigation, navigationRequired, true);
    }
    public boolean requiresMatchTemplate() { return matchTemplateRequired; }
    public AcousticTopology withNavigation(NavigationGraph graph) {
        return new AcousticTopology(this, Objects.requireNonNull(graph), null, true, matchTemplateRequired);
    }
    public AcousticTopology withStagedNavigation(StagedNavigationArtifact artifact) {
        return new AcousticTopology(this, null, Objects.requireNonNull(artifact), true, matchTemplateRequired);
    }
    AcousticTopology requiringNavigation() {
        return new AcousticTopology(this, navigation, stagedNavigation, true, matchTemplateRequired);
    }
    public boolean requiresNavigation() { return navigationRequired; }
    public boolean hasNavigationOutput() { return navigation != null || stagedNavigation != null; }
    public NavigationGraph navigation() { return navigation; }
    public StagedNavigationArtifact stagedNavigation() { return stagedNavigation; }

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
