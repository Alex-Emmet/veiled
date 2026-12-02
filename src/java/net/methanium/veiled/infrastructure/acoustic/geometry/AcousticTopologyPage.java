package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.Objects;

public final class AcousticTopologyPage {
    public static final long NO_ROOM = -1;
    private final AcousticPageKey key;
    private final AcousticCellType[] cells;
    private final long[] rooms;
    private final PortalDescriptor[] portals;
    private final int nonSolidCount;
    private final int portalCount;

    public AcousticTopologyPage(AcousticPageKey key, AcousticCellType[] cells, long[] rooms, List<PortalDescriptor> portals) {
        this(key, cells, Objects.requireNonNull(rooms), portals, false);
    }

    static AcousticTopologyPage classified(AcousticPageKey key, AcousticCellType[] cells, List<PortalDescriptor> portals) {
        return new AcousticTopologyPage(key, cells, null, portals, true);
    }

    private AcousticTopologyPage(AcousticPageKey key, AcousticCellType[] cells, long[] rooms, List<PortalDescriptor> portals,
            boolean assignPlaceholders) {
        this.key = Objects.requireNonNull(key);
        if (cells.length != AcousticPageKey.CELL_COUNT || rooms != null && rooms.length != AcousticPageKey.CELL_COUNT)
            throw new IllegalArgumentException("Acoustic section arrays do not match its cell count");
        this.cells = cells.clone();
        this.rooms = assignPlaceholders ? new long[cells.length] : rooms.clone();
        this.portals = new PortalDescriptor[AcousticPageKey.CELL_COUNT];
        for (var portal : portals) {
            int index = AcousticPageKey.localCell(portal.position());
            if (!key.equals(AcousticPageKey.containing(portal.position())) || this.portals[index] != null)
                throw new IllegalArgumentException("Invalid or duplicate portal in acoustic section");
            this.portals[index] = portal;
        }
        int present = 0;
        for (int index = 0; index < this.cells.length; index++) {
            var type = Objects.requireNonNull(this.cells[index]);
            if ((type == AcousticCellType.PORTAL) != (this.portals[index] != null))
                throw new IllegalArgumentException("Acoustic portal geometry disagrees with section cell");
            boolean hasRoom = mediumAt(index, true) != null;
            if (assignPlaceholders && !hasRoom) this.rooms[index] = NO_ROOM;
            if (hasRoom ? this.rooms[index] < 0 : this.rooms[index] != NO_ROOM)
                throw new IllegalArgumentException("Acoustic room membership disagrees with section cell");
            if (type != AcousticCellType.SOLID) present++;
        }
        if (present == 0) throw new IllegalArgumentException("All-solid acoustic sections must be omitted");
        nonSolidCount = present;
        portalCount = portals.size();
    }

    public AcousticPageKey key() { return key; }
    public AcousticCellType typeAt(int localCell) { return cells[localCell]; }
    // Room IDs identify the smallest connected cell by directory ordinal and local cell index.
    public long roomAt(int localCell) { return rooms[localCell]; }
    public PortalDescriptor portalAt(int localCell) { return portals[localCell]; }
    void forEachPortal(java.util.function.Consumer<PortalDescriptor> consume) {
        if (portalCount == 0) return;
        for (var portal : portals) {
            if (portal != null) consume.accept(portal);
        }
    }

    public FaceMask blockedFacesAt(int localCell) {
        return PublishedAcousticGeometry.blockedFaces(mediumAt(localCell, true), portals[localCell]);
    }
    int nonSolidCount() { return nonSolidCount; }
    long estimatedBytes() { return 256L + 24L * AcousticPageKey.CELL_COUNT + 128L * portalCount; }

    AcousticTopologyPage transform(UnaryOperator<PortalDescriptor> transform, long[] labels) {
        var descriptors = new ArrayList<PortalDescriptor>(portalCount);
        for (var portal : portals) if (portal != null) descriptors.add(transform.apply(portal));
        return new AcousticTopologyPage(key, cells, labels == null ? rooms : labels, descriptors);
    }

    AcousticMedium mediumAt(int index, boolean includeDoorways) {
        return PublishedAcousticGeometry.medium(cells[index], portals[index], includeDoorways);
    }

    boolean canCross(int from, AcousticTopologyPage other, int to, Direction direction, boolean includeDoorways) {
        var medium = mediumAt(from, includeDoorways);
        return medium != null && medium == other.mediumAt(to, includeDoorways)
            && !PublishedAcousticGeometry.blockedFaces(medium, portals[from]).blocks(direction)
            && !PublishedAcousticGeometry.blockedFaces(medium, other.portals[to]).blocks(direction.getOpposite());
    }
}
