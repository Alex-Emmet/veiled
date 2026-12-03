package net.methanium.veiled.infrastructure.navigation.compilation;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorCrossing;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorTransition;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Corridor;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Gate;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Traversal;
import net.minecraft.world.phys.Vec3;

public final class LinearAuthoredCorridor {
    static final int SEMANTIC_FORMAT = RoadIndex.CORRIDOR_TRACE_SEMANTICS;
    static final int MAX_GATES = RoadIndex.MAX_CORRIDOR_GATES;

    private static final long NO_TRACE = -1;
    private static final int BITS_PER_CROSSING = 4;

    private static final BigDecimal BODY_RADIUS = exact(NavigationMovementProfile.BODY_WIDTH / 2);
    private static final BigDecimal BODY_HEIGHT = exact(NavigationMovementProfile.BODY_HEIGHT);

    record Request(LinearAuthoredCorridor corridor, Gate entry, Goal goal) {
        boolean startsAt(NavigationNode node) {
            return node.kind() == NavigationNodeKind.GROUND && corridor.cells.getFirst().contains(Sample.at(node.position()))
                && withinGate(corridor.from, node.position(), entry);
        }
    }

    sealed interface Goal permits PointGoal, RegionGoal {
        boolean accepts(NavigationNodeRef ref, NavigationNode node);
    }

    record PointGoal(NavigationNodeRef binding, Vec3 anchor, Gate gate) implements Goal {
        @Override public boolean accepts(NavigationNodeRef ref, NavigationNode node) {
            return binding.equals(ref) && node.kind() == NavigationNodeKind.GROUND && withinGate(anchor, node.position(), gate);
        }
    }

    record RegionGoal(PositionTarget target) implements Goal {
        @Override public boolean accepts(NavigationNodeRef ref, NavigationNode node) {
            var p = node.position();
            return node.kind() == NavigationNodeKind.GROUND && target.contains(p.x, p.y, p.z);
        }
    }

    record Waypoint(UUID id, Vec3 position) {}
    record Crossing(UUID waypoint, int segment) {}
    record Transition(int section, long trace) {}
    record Proof(UUID corridorId, Direction direction, NavigationMovementProfile movement, int semanticFormat,
            int fromSection, int toSection, List<Crossing> crossings) {
        Proof { crossings = List.copyOf(crossings); }

        CorridorTransition evidence() {
            return new CorridorTransition(corridorId, direction, semanticFormat, fromSection, toSection,
                crossings.stream().map(crossing -> new CorridorCrossing(crossing.waypoint(), crossing.segment())).toList());
        }
    }

    private final UUID corridorId;
    private final Direction direction;
    private final NavigationMovementProfile profile;
    private final Set<Traversal> traversals;
    private final Vec3 from;
    private final List<Cell> cells;
    private final List<SectionGate> gates;
    private final RoadIndex.DirectedCorridor envelope;

    LinearAuthoredCorridor(Corridor source, Direction direction, Vec3 from, Vec3 to, NavigationMovementProfile profile) {
        this(source, direction, from, List.of(), to, profile);
    }

    LinearAuthoredCorridor(Corridor source, Direction direction, Vec3 from, List<Waypoint> waypoints, Vec3 to,
            NavigationMovementProfile profile) {
        this(new RoadIndex.DirectedCorridor(source.id(), direction, source.envelope(), source.traversals(), from,
            waypoints.stream().map(waypoint -> new RoadIndex.CorridorWaypoint(waypoint.id(), waypoint.position())).toList(), to), profile);
    }

    public LinearAuthoredCorridor(RoadIndex.DirectedCorridor envelope, NavigationMovementProfile profile) {
        this.envelope = envelope;
        corridorId = envelope.id();
        direction = envelope.direction();
        this.profile = profile;
        traversals = envelope.traversals();
        from = envelope.from();

        var sections = new ArrayList<Cell>();
        var boundaries = new ArrayList<SectionGate>();
        var previous = from;
        for (var waypoint : envelope.waypoints()) {
            var anchor = waypoint.position();
            var incoming = new Cell(envelope, previous, anchor);
            if (previous.equals(anchor)) throw new IllegalArgumentException("Degenerate ordered corridor section");
            sections.add(incoming);
            boundaries.add(new SectionGate(waypoint.id(), incoming, new Cell(envelope, anchor, anchor)));
            previous = anchor;
        }
        var to = envelope.to();
        if (!boundaries.isEmpty() && previous.equals(to)) throw new IllegalArgumentException("Degenerate final corridor section");
        sections.add(new Cell(envelope, previous, to));
        cells = List.copyOf(sections);
        gates = List.copyOf(boundaries);
    }

    int finalSection() {
        return gates.size();
    }

    RoadIndex.DirectedCorridor envelope() { return envelope; }

    public int observedSection(Vec3 start, Vec3 finish, int section, int minimum, int maximum) {
        var begin = Sample.at(start);
        var end = Sample.at(finish);
        if (!cells.get(section).contains(begin)) return -1;

        var reached = new long[cells.size()];
        Arrays.fill(reached, NO_TRACE);
        advance(begin, end, 0, section, 0, reached, maximum);
        for (int next = maximum; next > section; next--) {
            if (reached[next] != NO_TRACE) return next;
        }

        // Reverse a previously permitted internal transition through the same aperture.
        for (int next = section - 1; next >= minimum; next--) {
            Arrays.fill(reached, NO_TRACE);
            if (cells.get(next).contains(end)) advance(end, begin, 0, next, 0, reached, section);
            if (reached[section] != NO_TRACE) return next;
        }
        return cells.get(section).contains(end) ? section : -1;
    }

    Proof proof(int fromSection, int toSection, long trace) {
        var crossings = new ArrayList<Crossing>(toSection - fromSection);
        for (int gate = fromSection; gate < toSection; gate++) {
            crossings.add(new Crossing(gates.get(gate).id(), (int) (trace >>> (BITS_PER_CROSSING * gate) & 0xf)));
        }
        return new Proof(corridorId, direction, profile, SEMANTIC_FORMAT, fromSection, toSection, crossings);
    }

    List<Transition> transitions(Vec3 start, NavigationPage.Arc arc, int fromSection) {
        var traversal = switch (arc.traversal()) {
            case WALK -> Traversal.WALK;
            case CLIMB -> Traversal.CLIMB;
            case JUMP -> Traversal.JUMP;
        };
        var motion = arc.motion();
        if (!traversals.contains(traversal) || motion == null || motion.profile() != profile) return List.of();

        var begin = Sample.at(start);
        if (!cells.get(fromSection).contains(begin)) return List.of();

        var traces = new long[cells.size()];
        Arrays.fill(traces, NO_TRACE);
        traces[fromSection] = 0;
        for (int segment = 0; segment < motion.ends().size(); segment++) {
            var end = Sample.at(motion.ends().get(segment));
            var next = new long[cells.size()];
            Arrays.fill(next, NO_TRACE);
            for (int section = fromSection; section < traces.length; section++) {
                if (traces[section] != NO_TRACE) advance(begin, end, segment, section, traces[section], next, gates.size());
            }
            traces = next;
            begin = end;
        }

        var reached = new ArrayList<Transition>();
        for (int section = fromSection; section < traces.length; section++) {
            if (traces[section] != NO_TRACE) reached.add(new Transition(section, traces[section]));
        }
        return reached;
    }

    private void advance(Sample begin, Sample end, int segment, int section, long trace, long[] reached, int maximum) {
        Fraction previous = null;
        while (true) {
            var cell = cells.get(section);
            if (reached[section] == NO_TRACE && cell.contains(end)) reached[section] = trace;
            if (section == maximum) return;

            var gate = gates.get(section);
            var fraction = gate.crossing(begin, end);
            if (fraction == null || previous != null && !fraction.after(previous)) return;

            var crossing = begin.interpolate(end, fraction);
            if (!gate.aperture().contains(crossing) || !cell.contains(crossing)
                    || !cells.get(section + 1).contains(crossing)) return;

            trace |= (long) segment << (BITS_PER_CROSSING * section);
            section++;
            previous = fraction;
        }
    }

    private record SectionGate(UUID id, Cell incoming, Cell aperture) {
        Fraction crossing(Sample begin, Sample end) {
            // The plane through the waypoint faces along the incoming section in this direction.
            var before = signedDistance(begin);
            var after = signedDistance(end);
            return before.signum() < 0 && after.signum() >= 0
                ? new Fraction(before.negate(), after.subtract(before)) : null;
        }

        private BigDecimal signedDistance(Sample point) {
            return point.x().subtract(aperture.from.x()).multiply(incoming.dx)
                .add(point.y().subtract(aperture.from.y()).multiply(incoming.dy))
                .add(point.z().subtract(aperture.from.z()).multiply(incoming.dz));
        }
    }

    private record Fraction(BigDecimal numerator, BigDecimal denominator) {
        boolean after(Fraction other) {
            return numerator.multiply(other.denominator).compareTo(other.numerator.multiply(denominator)) > 0;
        }
    }

    private record Sample(BigDecimal x, BigDecimal y, BigDecimal z, BigDecimal scale) {
        static Sample at(Vec3 position) {
            return new Sample(exact(position.x), exact(position.y), exact(position.z), BigDecimal.ONE);
        }

        Sample interpolate(Sample end, Fraction fraction) {
            var b = fraction.numerator;
            var a = fraction.denominator.subtract(b);
            return new Sample(x.multiply(a).add(end.x.multiply(b)), y.multiply(a).add(end.y.multiply(b)),
                z.multiply(a).add(end.z.multiply(b)), fraction.denominator);
        }
    }

    private static final class Cell {
        private final Sample from;
        private final BigDecimal dx, dy, dz, lengthSquared, widthSquared, below, above;

        Cell(RoadIndex.DirectedCorridor source, Vec3 from, Vec3 to) {
            this.from = Sample.at(from);
            dx = exact(to.x).subtract(this.from.x());
            dy = exact(to.y).subtract(this.from.y());
            dz = exact(to.z).subtract(this.from.z());
            lengthSquared = square(dx).add(square(dz));
            widthSquared = square(exact(source.envelope().halfWidth()));
            below = exact(source.envelope().belowFeet());
            above = exact(source.envelope().aboveFeet());
        }

        boolean contains(Sample point) {
            var x = point.x().subtract(from.x().multiply(point.scale()));
            var y = point.y().subtract(from.y().multiply(point.scale()));
            var z = point.z().subtract(from.z().multiply(point.scale()));

            // The source volume sweeps a horizontal disc and vertical interval along the section.
            // Its convexity makes checking both body boxes sufficient for each linear movement segment.
            for (var bodyY : new BigDecimal[]{y, y.add(BODY_HEIGHT.multiply(point.scale()))}) {
                var range = heightRange(bodyY, point.scale());
                if (range == null) return false;
                var radius = BODY_RADIUS.multiply(point.scale());
                for (var bodyX : new BigDecimal[]{x.subtract(radius), x.add(radius)}) {
                    if (!containsHorizontal(bodyX, z.subtract(radius), range, point.scale())
                            || !containsHorizontal(bodyX, z.add(radius), range, point.scale())) return false;
                }
            }
            return true;
        }

        private record Range(BigDecimal first, BigDecimal last, BigDecimal denominator) {}

        private Range heightRange(BigDecimal y, BigDecimal scale) {
            var low = y.subtract(above.multiply(scale));
            var high = y.add(below.multiply(scale));
            int rise = dy.signum();
            if (rise == 0) {
                return low.signum() <= 0 && high.signum() >= 0 ? new Range(BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE) : null;
            }

            var denominator = dy.abs().multiply(scale);
            var first = (rise > 0 ? low : high.negate()).max(BigDecimal.ZERO);
            var last = (rise > 0 ? high : low.negate()).min(denominator);
            return first.compareTo(last) <= 0 ? new Range(first, last, denominator) : null;
        }

        private boolean containsHorizontal(BigDecimal x, BigDecimal z, Range range, BigDecimal scale) {
            var dx = this.dx.multiply(scale);
            var dz = this.dz.multiply(scale);
            var lengthSquared = this.lengthSquared.multiply(square(scale));
            var widthSquared = this.widthSquared.multiply(square(scale));
            if (lengthSquared.signum() == 0) return square(x).add(square(z)).compareTo(widthSquared) <= 0;

            var along = dx.multiply(x).add(dz.multiply(z));
            var projection = along.multiply(range.denominator());
            var clamped = projection.max(range.first().multiply(lengthSquared)).min(range.last().multiply(lengthSquared));
            if (projection.compareTo(clamped) == 0) {
                var across = dx.multiply(z).subtract(dz.multiply(x));
                return square(across).compareTo(widthSquared.multiply(lengthSquared)) <= 0;
            }

            var t = projection.compareTo(clamped) < 0 ? range.first() : range.last();
            var endX = x.multiply(range.denominator()).subtract(dx.multiply(t));
            var endZ = z.multiply(range.denominator()).subtract(dz.multiply(t));
            return square(endX).add(square(endZ)).compareTo(widthSquared.multiply(square(range.denominator()))) <= 0;
        }
    }

    private static boolean withinGate(Vec3 anchor, Vec3 pose, Gate gate) {
        var x = exact(pose.x).subtract(exact(anchor.x));
        var y = exact(pose.y).subtract(exact(anchor.y));
        var z = exact(pose.z).subtract(exact(anchor.z));
        return y.abs().compareTo(exact(gate.vertical())) <= 0
            && square(x).add(square(z)).compareTo(square(exact(gate.horizontal()))) <= 0;
    }

    private static BigDecimal exact(double value) {
        return new BigDecimal(value);
    }

    private static BigDecimal square(BigDecimal value) {
        return value.multiply(value);
    }
}
