package net.methanium.veiled.infrastructure.navigation.path;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.LinearMotion;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Envelope;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Traversal;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class RoadIndex {
    public static final int PIECES_PER_PAGE = 64;
    public static final int PORTALS_PER_PAGE = 256;
    public static final int RECORDS_PER_PAGE = 128;
    public static final int MAX_DESTINATION_HINTS = 1_024;
    public static final int POLICY_RECORDS_PER_PAGE = MAX_DESTINATION_HINTS;
    public static final int CORRIDOR_TRACE_SEMANTICS = 2;
    public static final int MAX_CORRIDOR_GATES = 15;

    private RoadIndex() {}

    public static long policyPage(UUID point, long pages) {
        return Long.remainderUnsigned(point.getMostSignificantBits() ^ point.getLeastSignificantBits(), pages);
    }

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

    public sealed interface Page permits Absent, Point, Spatial, Outgoing, Destination, Policy, Approach, Dependencies,
            Geometry, Interior, InteriorRange, Suffix, EntryJoin, EntryOrigin {}
    public record Transfer(Page page, Map<RoadAssetKey, Page> bundled) {}
    public record Absent(NavigationPageId spatialSuccessor, boolean directoryRange) implements Page {
        public Absent(NavigationPageId spatialSuccessor) { this(spatialSuccessor, true); }
        public Absent() { this(null, false); }

        boolean coversAfter(NavigationPageId requested, NavigationPageId coordinate) {
            return directoryRange && coordinate.compareTo(requested) > 0
                && (spatialSuccessor == null || coordinate.compareTo(spatialSuccessor) < 0);
        }
    }
    public record NodeGate(UUID id, double horizontalRadius, double verticalTolerance) {
        public NodeGate {
            Objects.requireNonNull(id);
            if (!Double.isFinite(horizontalRadius) || horizontalRadius < 0
                    || !Double.isFinite(verticalTolerance) || verticalTolerance < 0)
                throw new IllegalArgumentException("Invalid road node gate");
        }
    }

    public record Point(CompiledPathNetwork.Point point, NodeGate gate) implements Page {
        public Point(CompiledPathNetwork.Point point) { this(point, null); }
    }
    public record EntryJoin(UUID region, UUID point, long outgoingPage, long passage, PhysicalArcRef witness,
            Vec3 origin, Vec3 min, Vec3 max) implements Page {
        public EntryJoin {
            Objects.requireNonNull(region);
            Objects.requireNonNull(point);
            Objects.requireNonNull(witness);
            if (outgoingPage < 0 || passage < 0 || !CompiledPathPiece.validPosition(origin)
                    || !witness.from().page().equals(NavigationPageId.containing(origin))
                    || !CompiledPathPiece.validPosition(min) || !CompiledPathPiece.validPosition(max)
                    || min.x >= max.x || min.y >= max.y || min.z >= max.z)
                throw new IllegalArgumentException("Invalid road entry join");
        }

        public boolean contains(Vec3 feet) { return contains(min, max, feet); }

        public static boolean contains(Vec3 min, Vec3 max, Vec3 feet) {
            // Eroding the convex region by the body makes endpoint bounds sufficient for a linear sweep.
            var x = new BigDecimal(feet.x);
            var y = new BigDecimal(feet.y);
            var z = new BigDecimal(feet.z);
            return x.subtract(BODY_RADIUS).compareTo(new BigDecimal(min.x)) >= 0
                && x.add(BODY_RADIUS).compareTo(new BigDecimal(max.x)) <= 0
                && y.compareTo(new BigDecimal(min.y)) >= 0 && y.add(BODY_HEIGHT).compareTo(new BigDecimal(max.y)) <= 0
                && z.subtract(BODY_RADIUS).compareTo(new BigDecimal(min.z)) >= 0
                && z.add(BODY_RADIUS).compareTo(new BigDecimal(max.z)) <= 0;
        }

        private static final BigDecimal BODY_RADIUS = new BigDecimal(NavigationMovementProfile.BODY_WIDTH / 2);
        private static final BigDecimal BODY_HEIGHT = new BigDecimal(NavigationMovementProfile.BODY_HEIGHT);
    }

    public record EntryOrigin(List<UUID> bindings, boolean more) implements Page {
        public EntryOrigin {
            bindings = List.copyOf(bindings);
            if (bindings.isEmpty() || bindings.size() > RECORDS_PER_PAGE || more && bindings.size() != RECORDS_PER_PAGE
                    || Set.copyOf(bindings).size() != bindings.size())
                throw new IllegalArgumentException("Invalid road entry origin page");
        }
    }
    public record Spatial(List<CompiledPathNetwork.Point> points, boolean more) implements Page {
        public Spatial { points = List.copyOf(points); }
    }
    public record Outgoing(List<Descriptor> routes, boolean more) implements Page {
        public Outgoing { routes = List.copyOf(routes); }
    }
    public record DestinationHint(UUID point, double cost, long nextPassage, boolean hasApproach,
            UUID nextPoint, long nextRoadPage) {
        public DestinationHint {
            Objects.requireNonNull(point);
            if (!Double.isFinite(cost) || cost < 0 || nextPassage < 0
                    || (nextPoint == null ? !hasApproach || nextRoadPage != -1 : nextRoadPage < 0 || nextPoint.equals(point)))
                throw new IllegalArgumentException("Invalid road destination hint");
        }
    }
    // A positive policy page count certifies a complete destination policy split across Policy pages.
    public record Destination(PositionRegion target, List<DestinationHint> hints, long policyPages, boolean rangedPolicy) implements Page {
        public Destination {
            hints = sortedHints(hints, MAX_DESTINATION_HINTS);
            if (target == null && !hints.isEmpty() || policyPages < 0 || policyPages > 0 && (target == null || !hints.isEmpty()))
                throw new IllegalArgumentException("Invalid road destination hints");
            if (rangedPolicy && policyPages == 0) throw new IllegalArgumentException("Empty destination policy range");
        }
        public Destination(PositionRegion target, List<DestinationHint> hints, long policyPages) {
            this(target, hints, policyPages, false);
        }
        public Destination(PositionRegion target, List<DestinationHint> hints) { this(target, hints, 0); }
        public Destination(PositionRegion target) { this(target, List.of()); }
        public Destination() { this(null); }

        public long retainedUnits() { return 1L + 8L * hints.size(); }

        public DestinationHint hint(UUID point) { return findHint(hints, point); }
    }
    public record PolicyRange(UUID firstPoint, long page) {
        public PolicyRange {
            Objects.requireNonNull(firstPoint);
            if (page < 0) throw new IllegalArgumentException("Invalid destination policy child page");
        }
    }

    public record Policy(long pages, List<DestinationHint> hints, List<PolicyRange> ranges) implements Page {
        public Policy {
            hints = sortedHints(hints, POLICY_RECORDS_PER_PAGE);
            ranges = List.copyOf(ranges);
            if (pages < 0 || pages == 0 && hints.isEmpty() == ranges.isEmpty()
                    || !ranges.isEmpty() && (pages != 0 || ranges.size() > POLICY_RECORDS_PER_PAGE))
                throw new IllegalArgumentException("Invalid destination policy page");
            for (int i = 1; i < ranges.size(); i++) {
                if (ranges.get(i - 1).firstPoint().compareTo(ranges.get(i).firstPoint()) >= 0
                        || ranges.get(i - 1).page() >= ranges.get(i).page())
                    throw new IllegalArgumentException("Unsorted destination policy ranges");
            }
        }

        public Policy(long pages, List<DestinationHint> hints) { this(pages, hints, List.of()); }

        public long retainedUnits() { return 1L + 8L * hints.size() + 3L * ranges.size(); }

        public DestinationHint hint(UUID point) { return findHint(hints, point); }

        public long range(UUID point) {
            int low = 0;
            int high = ranges.size() - 1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                if (ranges.get(middle).firstPoint().compareTo(point) <= 0) low = middle + 1;
                else high = middle - 1;
            }
            return high < 0 ? -1 : ranges.get(high).page();
        }
    }

    private static DestinationHint findHint(List<DestinationHint> hints, UUID point) {
        int low = 0;
        int high = hints.size() - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            var hint = hints.get(middle);
            int order = hint.point().compareTo(point);
            if (order == 0) return hint;
            if (order < 0) low = middle + 1;
            else high = middle - 1;
        }
        return null;
    }

    private static List<DestinationHint> sortedHints(List<DestinationHint> hints, int limit) {
        hints = List.copyOf(hints);
        if (hints.size() > limit) throw new IllegalArgumentException("Too many road destination hints");
        for (int i = 1; i < hints.size(); i++) {
            if (hints.get(i - 1).point().compareTo(hints.get(i).point()) >= 0)
                throw new IllegalArgumentException("Unsorted road destination hints");
        }
        return hints;
    }

    public record Approach(Descriptor route) implements Page {}
    public record Dependencies(List<BlockPos> positions, boolean more, List<Long> lastPieces) implements Page {
        public Dependencies {
            positions = List.copyOf(positions);
            lastPieces = List.copyOf(lastPieces);
            if (!lastPieces.isEmpty() && (lastPieces.size() != positions.size() || lastPieces.stream().anyMatch(piece -> piece < 0)))
                throw new IllegalArgumentException("Invalid road dependency occurrences");
        }

        public Dependencies(List<BlockPos> positions, boolean more) { this(positions, more, List.of()); }
    }
    public record Suffix(List<Double> costs) implements Page {
        public Suffix {
            costs = List.copyOf(costs);
            if (costs.isEmpty() || costs.size() > PIECES_PER_PAGE)
                throw new IllegalArgumentException("Invalid road suffix extent");
            double previous = Double.POSITIVE_INFINITY;
            for (double cost : costs) {
                if (!Double.isFinite(cost) || cost < 0 || cost > previous)
                    throw new IllegalArgumentException("Invalid road suffix cost");
                previous = cost;
            }
        }
    }
    public record CorridorCrossing(UUID waypoint, int segment) {
        public CorridorCrossing {
            Objects.requireNonNull(waypoint);
            if (segment < 0 || segment >= LinearMotion.MAX_ENDS) throw new IllegalArgumentException("Invalid checked segment");
        }
    }

    public record CorridorTransition(UUID corridor, Direction direction, int semantic, int fromSection, int toSection,
            List<CorridorCrossing> crossings) {
        public CorridorTransition {
            Objects.requireNonNull(corridor);
            Objects.requireNonNull(direction);
            crossings = List.copyOf(crossings);
            if (semantic != CORRIDOR_TRACE_SEMANTICS || fromSection < 0 || toSection < fromSection
                    || toSection > MAX_CORRIDOR_GATES || crossings.size() != toSection - fromSection)
                throw new IllegalArgumentException("Invalid corridor transition");
            for (int i = 1; i < crossings.size(); i++) {
                if (crossings.get(i).segment() < crossings.get(i - 1).segment())
                    throw new IllegalArgumentException("Unordered checked segments");
            }
        }
    }

    public record CorridorWitness(PhysicalArcRef physical, CorridorTransition transition) {
        public CorridorWitness {
            Objects.requireNonNull(physical);
            Objects.requireNonNull(transition);
        }
    }

    public record CorridorWaypoint(UUID id, Vec3 position) {
        public CorridorWaypoint {
            Objects.requireNonNull(id);
            if (!CompiledPathPiece.validPosition(position)) throw new IllegalArgumentException("Invalid road corridor waypoint");
        }
    }

    public record DirectedCorridor(UUID id, Direction direction, Envelope envelope, Set<Traversal> traversals,
            Vec3 from, List<CorridorWaypoint> waypoints, Vec3 to) {
        public DirectedCorridor {
            Objects.requireNonNull(id);
            Objects.requireNonNull(direction);
            Objects.requireNonNull(envelope);
            traversals = Set.copyOf(traversals);
            waypoints = List.copyOf(waypoints);
            if (traversals.isEmpty() || !CompiledPathPiece.validPosition(from) || !CompiledPathPiece.validPosition(to)
                    || waypoints.size() > MAX_CORRIDOR_GATES)
                throw new IllegalArgumentException("Invalid directed road corridor envelope");
        }

        public long retainedUnits() { return 4L + 2L * waypoints.size(); }

        boolean covers(CorridorTransition transition) {
            if (!transition.corridor().equals(id) || transition.direction() != direction
                    || transition.toSection() > waypoints.size()) return false;
            for (int i = 0; i < transition.crossings().size(); i++) {
                if (!transition.crossings().get(i).waypoint().equals(waypoints.get(transition.fromSection() + i).id())) return false;
            }
            return true;
        }
    }

    public record Geometry(List<CompiledPathPiece> pieces, List<CorridorWitness> corridorWitnesses,
            DirectedCorridor corridor) implements Page {
        public Geometry {
            pieces = List.copyOf(pieces);
            corridorWitnesses = List.copyOf(corridorWitnesses);
            if (!corridorWitnesses.isEmpty() && corridorWitnesses.size() != pieces.size())
                throw new IllegalArgumentException("Invalid corridor witness count");
            if (corridor != null && (corridorWitnesses.isEmpty() || !pieces.getFirst().from().equals(corridor.from())
                    || corridorWitnesses.stream().anyMatch(witness -> !corridor.covers(witness.transition()))))
                throw new IllegalArgumentException("Corridor envelope disagrees with its witnesses");
        }

        public Geometry(List<CompiledPathPiece> pieces, List<CorridorWitness> corridorWitnesses) {
            this(pieces, corridorWitnesses, null);
        }

        public Geometry(List<CompiledPathPiece> pieces) { this(pieces, List.of()); }
    }
    public record Interior(List<Entry> entries, boolean more) implements Page {
        public Interior { entries = List.copyOf(entries); }
    }
    public record InteriorRange(long firstOrdinal, long lastOrdinal) implements Page {
        public InteriorRange {
            if (firstOrdinal < 0 || lastOrdinal < firstOrdinal) throw new IllegalArgumentException("Invalid road interior range");
        }
    }
}
