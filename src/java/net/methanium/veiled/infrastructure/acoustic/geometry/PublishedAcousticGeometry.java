package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/** Immutable face connectivity shared by room compilation and night confinement. */
public final class PublishedAcousticGeometry {
    private final AcousticGrid grid;
    private final Map<Integer, PortalDescriptor> portalsByIndex;
    private final boolean includeDoorways;

    public PublishedAcousticGeometry(AcousticGrid grid, List<PortalDescriptor> portals) {
        this(grid, portals, true);
    }

    PublishedAcousticGeometry(AcousticGrid grid, List<PortalDescriptor> portals, boolean includeDoorways) {
        this(grid, portals, includeDoorways, () -> {});
    }

    PublishedAcousticGeometry(AcousticGrid grid, List<PortalDescriptor> portals, boolean includeDoorways, Runnable checkpoint) {
        this.grid = grid;
        this.includeDoorways = includeDoorways;
        var lookup = new HashMap<Integer, PortalDescriptor>();
        for (var portal : portals) {
            checkpoint.run();
            int index = grid.index(portal.position());
            if (index < 0 || grid.typeAt(index) != AcousticCellType.PORTAL)
                throw new IllegalArgumentException("Invalid acoustic portal at " + portal.position());
            if (lookup.putIfAbsent(index, portal) != null)
                throw new IllegalArgumentException("Duplicate acoustic portal at " + portal.position());
        }
        portalsByIndex = Map.copyOf(lookup);
    }

    PortalDescriptor portalAt(int index) { return portalsByIndex.get(index); }

    public AcousticMedium mediumAt(int index) {
        if (index < 0 || index >= grid.cellCount()) return null;
        return medium(grid.typeAt(index), portalsByIndex.get(index), includeDoorways);
    }

    static AcousticMedium medium(AcousticCellType type, PortalDescriptor portal, boolean includeDoorways) {
        return switch (type) {
            case AIR -> AcousticMedium.AIR;
            case WATER -> AcousticMedium.WATER;
            case PORTAL -> portal != null && (includeDoorways || portal.kind() == PortalKind.TRAPDOOR) ? portal.medium() : null;
            default -> null;
        };
    }

    public FaceMask blockedFacesAt(int index) {
        return blockedFaces(mediumAt(index), portalsByIndex.get(index));
    }

    static FaceMask blockedFaces(AcousticMedium medium, PortalDescriptor portal) {
        if (medium == null) return FaceMask.ALL;
        if (portal != null && portal.decorative()) return FaceMask.NONE;
        if (portal != null && portal.kind() == PortalKind.DOOR) {
            // The door voxel's free volume joins the room on the closed panel's free side.
            var otherHalf = portal.doorHalf() == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                ? Direction.DOWN : Direction.UP;
            int allowed = FaceMask.blocking(portal.closedPanelFace().getOpposite()).bits() | FaceMask.blocking(otherHalf).bits();
            return new FaceMask(FaceMask.ALL.bits() & ~allowed);
        }
        return portal != null ? FaceMask.blocking(portal.referenceFace()) : FaceMask.NONE;
    }

    public boolean canCross(int from, int to, Direction direction) {
        var source = mediumAt(from);
        return source != null && source == mediumAt(to)
            && !blockedFacesAt(from).blocks(direction)
            && !blockedFacesAt(to).blocks(direction.getOpposite());
    }

    // Compare partitions, allowing stored IDs to differ from flood-fill numbering.
    public void validateRooms(NightRoomIndex rooms) {
        validateRooms(rooms, () -> {});
    }

    public void validateRooms(NightRoomIndex rooms, Runnable checkpoint) {
        var expected = NightRoomIndexBuilder.buildAll(grid, this, checkpoint);
        var forward = new HashMap<Integer, Integer>();
        var reverse = new HashMap<Integer, Integer>();
        for (int i = 0; i < grid.cellCount(); i++) {
            if ((i & 4095) == 0) checkpoint.run();
            int actual = rooms.roomAtIndex(i);
            int rebuilt = expected.roomAtIndex(i);
            if ((actual == NightRoomIndex.NO_ROOM) != (rebuilt == NightRoomIndex.NO_ROOM))
                throw new IllegalArgumentException("Night room membership disagrees with published geometry");
            if (actual == NightRoomIndex.NO_ROOM) continue;
            Integer oldActual = forward.putIfAbsent(rebuilt, actual);
            Integer oldRebuilt = reverse.putIfAbsent(actual, rebuilt);
            if ((oldActual != null && oldActual != actual) || (oldRebuilt != null && oldRebuilt != rebuilt))
                throw new IllegalArgumentException("Night room connectivity disagrees with published geometry");
        }
    }
}
