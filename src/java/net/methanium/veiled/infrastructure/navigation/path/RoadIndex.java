package net.methanium.veiled.infrastructure.navigation.path;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class RoadIndex {
    public static final int PIECES_PER_PAGE = 64;
    public static final int PORTALS_PER_PAGE = 256;
    public static final int RECORDS_PER_PAGE = 128;

    private RoadIndex() {}

    public record Descriptor(long id, UUID linkId, UUID fromId, UUID toId, DestinationKey destination,
            PositionRegion target, Vec3 from, Vec3 to, double cost, long pieces, long chunks, long dependencies,
            String portalDigest) {
        public Descriptor {
            Objects.requireNonNull(fromId);
            Objects.requireNonNull(from);
            Objects.requireNonNull(to);
            Objects.requireNonNull(portalDigest);
            if (id < 0 || !CompiledPathPiece.validPosition(from) || !CompiledPathPiece.validPosition(to)
                    || !Double.isFinite(cost) || cost < 0 || cost + 1e-9 < from.distanceTo(to) || pieces < 0
                    || chunks != Math.ceilDiv(pieces, PIECES_PER_PAGE) || dependencies < 0
                    || !portalDigest.matches("[0-9a-f]{64}") || (dependencies == 0) != PathPortalDigest.EMPTY.equals(portalDigest)
                    || (pieces == 0) != (cost == 0))
                throw new IllegalArgumentException("Invalid road descriptor");
            if (destination == null) {
                if (linkId == null || toId == null || target != null || fromId.equals(toId) || pieces == 0)
                    throw new IllegalArgumentException("Invalid directed road descriptor");
            } else if (linkId != null || toId != null || target == null || !destination.equals(
                        target.objectId() == null ? DestinationKey.of(target) : DestinationKey.authored(target))
                    || !target.target().contains(to.x, to.y, to.z) || pieces == 0 && !from.equals(to)) {
                throw new IllegalArgumentException("Invalid road approach descriptor");
            }
        }
    }

    public record Entry(NavigationNodeRef witness, Vec3 position, UUID fromId, long outgoingPage, int outgoingOffset,
            long firstPiece) {
        public Entry {
            Objects.requireNonNull(witness);
            Objects.requireNonNull(fromId);
            if (!CompiledPathPiece.validPosition(position) || !witness.page().equals(NavigationPageId.containing(position))
                    || outgoingPage < 0 || outgoingOffset < 0 || outgoingOffset >= RECORDS_PER_PAGE || firstPiece <= 0)
                throw new IllegalArgumentException("Invalid witnessed road entry");
        }
    }

    public sealed interface Page permits Absent, Point, Spatial, Outgoing, Destination, Approach, Dependencies, Geometry, Interior {}
    public record Absent(NavigationPageId spatialSuccessor) implements Page {
        public Absent() { this(null); }
    }
    public record Point(CompiledPathNetwork.Point point) implements Page {}
    public record Spatial(List<CompiledPathNetwork.Point> points, boolean more) implements Page {
        public Spatial { points = List.copyOf(points); }
    }
    public record Outgoing(List<Descriptor> routes, boolean more) implements Page {
        public Outgoing { routes = List.copyOf(routes); }
    }
    public record Destination(PositionRegion target) implements Page {
        public Destination() { this(null); }
    }
    public record Approach(Descriptor route) implements Page {}
    public record Dependencies(List<BlockPos> positions, boolean more) implements Page {
        public Dependencies { positions = List.copyOf(positions); }
    }
    public record Geometry(List<CompiledPathPiece> pieces) implements Page {
        public Geometry { pieces = List.copyOf(pieces); }
    }
    public record Interior(List<Entry> entries, boolean more) implements Page {
        public Interior { entries = List.copyOf(entries); }
    }
}
