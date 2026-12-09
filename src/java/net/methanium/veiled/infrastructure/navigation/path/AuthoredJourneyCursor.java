package net.methanium.veiled.infrastructure.navigation.path;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.compilation.LinearAuthoredCorridor;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class AuthoredJourneyCursor {
    public enum State { TRACKING, WAITING_FOR_WINDOW, WAITING_FOR_GEOMETRY, WAITING_FOR_WORK, BLOCKED, COMPLETE, REATTACH }
    public enum Verification { PERMITTED, PENDING, BLOCKED }

    public record Pose(Vec3 feet, boolean grounded) {
        public Pose {
            if (!CompiledPathPiece.validPosition(feet)) throw new IllegalArgumentException("Invalid observed feet position");
        }
    }

    @FunctionalInterface
    public interface Movement {
        Verification verify(Vec3 from, Vec3 to, TraversalType traversal, List<BlockPos> portals,
            boolean supportedEnd, Vec3 landing);
    }

    private record Observation(Pose from, Pose to) {}

    private static final double STEP_HEIGHT = .6;

    private final long motionEpoch;
    private final int queueLimit;
    private final ArrayDeque<Observation> pending = new ArrayDeque<>();
    private GuidedRouteWindow window;
    private Pose latest;
    private Pose traced;
    private long sequence;
    private long nextGateOrdinal;
    private long sourceSegment;
    private int microsegment;
    private int section;
    private boolean started;
    private boolean reattach;
    private boolean complete;
    private boolean retreated;
    private RoadIndex.DirectedCorridor envelope;
    private LinearAuthoredCorridor corridor;

    public AuthoredJourneyCursor(GuidedRouteWindow first, long motionEpoch, long sequence, Pose pose, int queueLimit) {
        if (first.geometry().startSegment() != 0 || first.artifact().formatVersion() != PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT
                || motionEpoch < 0 || sequence < 0 || queueLimit <= 0 || !pose.grounded()
                || !first.geometry().route().waypoints().getFirst().equals(pose.feet()))
            throw new IllegalArgumentException("Guidance cursor requires a current supported pose at its proven start");
        window = first;
        this.motionEpoch = motionEpoch;
        this.sequence = sequence;
        this.queueLimit = queueLimit;
        latest = pose;
        traced = pose;
        pending.add(new Observation(pose, pose));
    }

    public long nextGateOrdinal() { return nextGateOrdinal; }
    public long sourceSegment() { return sourceSegment; }
    public Vec3 tracedFeet() { return traced.feet(); }

    public double fraction() {
        int index = Math.toIntExact(sourceSegment - window.geometry().startSegment());
        var points = window.geometry().route().waypoints();
        if (index >= points.size() - 1) return 1;
        var from = points.get(index);
        var direction = points.get(index + 1).subtract(from);
        double length = direction.lengthSqr();
        return length == 0 ? 0 : Math.clamp(traced.feet().subtract(from).dot(direction) / length, 0, 1);
    }

    public List<Vec3> displayConnector(NavigationSeedGeometry geometry, CompiledMovementPlan boundary,
            Set<BlockPos> blocked, Movement movement) {
        int index = Math.toIntExact(sourceSegment - window.geometry().startSegment());
        if (reattach || complete || !started || !pending.isEmpty() || !traced.grounded() || index >= window.spans().size())
            return List.of();

        var span = window.spans().get(index);
        if (span.corridor() == null || !span.corridor().equals(envelope) || span.traversal() != TraversalType.WALK
                || span.fromSection() != section || span.toSection() != section) return List.of();
        var gate = window.nodeGates().stream().filter(next -> next.gateOrdinal() == nextGateOrdinal).findFirst().orElse(null);
        if (gate == null || gate.incoming().occurrence() != span.occurrence() || gate.sourceExitSegment() <= sourceSegment + 1)
            return List.of();

        var points = window.geometry().route().waypoints();
        var start = points.get(index);
        var end = points.get(index + 1);
        var offset = end.subtract(start);
        double fraction = fraction();
        if (start.y != end.y || fraction <= 0 || fraction >= 1) return List.of();
        var physical = span.physical();
        var ends = physical.geometry().motion().ends();
        var microStart = microsegment == 0 ? physical.source().position() : ends.get(microsegment - 1);
        var microEnd = ends.get(microsegment);
        if (microStart.subtract(start).cross(offset).lengthSqr() != 0
                || microEnd.subtract(start).cross(offset).lengthSqr() != 0) return List.of();

        var anchor = start.lerp(end, fraction);
        var feet = traced.feet();
        if (feet.distanceToSqr(anchor) < 1e-8) return List.of();
        double alongStart = microStart.subtract(start).dot(offset);
        double alongEnd = microEnd.subtract(start).dot(offset);
        double alongFeet = feet.subtract(start).dot(offset);
        if (alongFeet <= alongStart || alongFeet >= alongEnd) return List.of();

        var seed = new NavigationSeedValidator(feet, false, geometry, boundary, blocked).to(anchor);
        if (seed == null || seed.traversal() != TraversalType.WALK || seed.passage().isEmpty()
                || !anchor.equals(seed.passage().getLast())) return List.of();

        var previous = feet;
        var portals = span.physical().geometry().portals();
        for (var point : seed.passage()) {
            double along = point.subtract(start).dot(offset);
            if (along <= alongStart || along >= alongEnd
                    || corridor.observedSection(previous, point, section, Math.max(0, section - 1),
                        Math.min(envelope.waypoints().size(), section + 1)) != section
                    || reachesGate(previous, point, gate.arrival())
                    || movement.verify(previous, point, TraversalType.WALK, portals, true, null) != Verification.PERMITTED)
                return List.of();
            previous = point;
        }
        return seed.passage();
    }

    private static boolean reachesGate(Vec3 from, Vec3 to, RoadIndex.Point gate) {
        var anchor = gate.point().position();
        var delta = to.subtract(from);
        double length = delta.horizontalDistanceSqr();
        double fraction = length == 0 ? 0 : Math.clamp(
            ((anchor.x - from.x) * delta.x + (anchor.z - from.z) * delta.z) / length, 0, 1);
        double radius = gate.gate().horizontalRadius();
        return from.lerp(to, fraction).subtract(anchor).horizontalDistanceSqr() <= radius * radius;
    }

    public boolean install(GuidedRouteWindow next) {
        long offset = next.geometry().startSegment();
        if (reattach || offset > sourceSegment || sourceSegment - offset > next.spans().size()
                || sourceSegment - offset == next.spans().size() && !next.geometry().last()
                || !next.continues(window)) return false;
        window = next;
        return true;
    }

    public void observe(long epoch, long nextSequence, Pose pose) {
        if (reattach || complete) return;
        if (epoch != motionEpoch || nextSequence != sequence + 1 || pending.size() >= queueLimit) {
            reattach = true;
            pending.clear();
            return;
        }
        pending.addLast(new Observation(latest, pose));
        latest = pose;
        sequence = nextSequence;
    }

    public State advance(int allowance, Movement movement) {
        if (reattach) return State.REATTACH;
        if (complete) return State.COMPLETE;
        while (true) {
            int index = Math.toIntExact(sourceSegment - window.geometry().startSegment());
            if (index == window.spans().size()) {
                if (!window.geometry().last()) return State.WAITING_FOR_WINDOW;
                if (sourceSegment == 0) {
                    if (allowance <= 0) return State.WAITING_FOR_WORK;
                    var end = traced.feet();
                    var verified = verified(movement.verify(end, end, TraversalType.WALK, List.of(), true, end));
                    if (verified != null) return verified;
                }
                complete = true;
                pending.clear();
                return State.COMPLETE;
            }
            if (pending.isEmpty()) return State.TRACKING;
            if (allowance-- <= 0) return State.WAITING_FOR_WORK;

            var span = window.spans().get(index);
            var expected = window.nodeGates().stream().filter(gate -> gate.sourceExitSegment() == sourceSegment + 1).findFirst().orElse(null);
            var sample = pending.getFirst();
            var state = span.entry() == null ? step(index, span, expected, stepped(sample), movement) : stepEntry(span, sample, movement);
            if (state != State.TRACKING) return state;
        }
    }

    private State step(int index, GuidanceSpan span, NodeGateOccurrence expected, Observation sample, Movement movement) {
        if (span.corridor() == null) return State.WAITING_FOR_GEOMETRY;
        if (!Objects.equals(envelope, span.corridor())) {
            envelope = span.corridor();
            corridor = new LinearAuthoredCorridor(envelope, span.physical().geometry().motion().profile());
        }
        if (!started) {
            microsegment = span.firstMicrosegment();
            section = span.fromSection();
            started = true;
        }

        var arc = span.physical();
        var ends = arc.geometry().motion().ends();
        var start = microsegment == 0 ? arc.source().position() : ends.get(microsegment - 1);
        var end = ends.get(microsegment);
        var from = sample.from().feet();
        var to = sample.to().feet();
        boolean finalMicrosegment = microsegment + 1 == span.endMicrosegment();
        boolean landing = microsegment + 1 == ends.size() && arc.target().kind() == NavigationNodeKind.GROUND;
        boolean terminalEnd = finalMicrosegment && window.geometry().last() && index == window.spans().size() - 1
            && span.origin().equals(window.terminal());
        boolean requiresGround = landing && (terminalEnd || span.traversal() == TraversalType.JUMP);
        boolean supported = sample.to().grounded();
        Vec3 retreat = retreat(from, to, start, end);
        Vec3 crossing = retreat != null ? retreat : expected != null && finalMicrosegment
            ? arrival(from, to, expected.arrival(), sample.from().grounded() && supported, supported)
            : endpoint(from, to, start, end, !retreated);
        if (retreat == null && expected == null) {
            if (terminalEnd) {
                var target = window.terminalTarget();
                if (!supported) crossing = null;
                else if (crossing == null || !sample.from().grounded() || !target.contains(crossing.x, crossing.y, crossing.z))
                    crossing = target.contains(to.x, to.y, to.z) ? to : null;
            } else if (requiresGround && crossing != null) {
                crossing = supported ? to : null;
            }
        }
        var finish = crossing == null ? to : crossing;

        int low = span.fromSection();
        int high = span.fromSection();
        for (var crossed : span.witness().transition().crossings()) {
            if (crossed.segment() < span.firstMicrosegment()) continue;
            if (crossed.segment() < microsegment) low++;
            if (crossed.segment() <= microsegment) high++;
        }
        int reached = corridor.observedSection(from, finish, section, low, high);
        if (reached < 0) return loseContinuity();
        if (crossing != null && reached != (retreat == null ? high : low)) {
            crossing = null;
            retreat = null;
            finish = to;
            reached = corridor.observedSection(from, finish, section, low, high);
            if (reached < 0) return loseContinuity();
        }

        boolean supportedEnd = retreat == null && crossing != null && (expected != null || requiresGround)
            || finish.equals(to) && supported;
        Vec3 floor = crossing == null || retreat != null ? null : expected != null ? expected.arrival().point().position()
            : requiresGround ? arc.target().position() : null;
        var verified = verified(movement.verify(from, finish, span.traversal(), arc.geometry().portals(), supportedEnd, floor));
        if (verified != null) return verified;
        section = reached;
        trace(sample, finish, supportedEnd);
        if (crossing == null) return State.TRACKING;
        if (retreat != null) {
            retreated = true;
            if (microsegment > span.firstMicrosegment()) {
                microsegment--;
            } else {
                if (index == 0) return loseContinuity();
                var previous = window.spans().get(index - 1);
                if (previous.occurrence() != span.occurrence()) return loseContinuity();
                sourceSegment--;
                microsegment = previous.endMicrosegment() - 1;
            }
        } else {
            if (finalMicrosegment && expected != null) {
                if (expected.gateOrdinal() != nextGateOrdinal) return loseContinuity();
                nextGateOrdinal = Math.incrementExact(nextGateOrdinal);
            }
            advanceMicrosegment(finalMicrosegment);
        }
        return State.TRACKING;
    }

    private State stepEntry(GuidanceSpan span, Observation sample, Movement movement) {
        if (!started) {
            microsegment = span.firstMicrosegment();
            started = true;
        }
        var entry = span.entry();
        var ends = span.physical().geometry().motion().ends();
        var start = microsegment == 0 ? entry.proof().origin() : ends.get(microsegment - 1);
        var from = sample.from().feet();
        var to = sample.to().feet();
        boolean atJoin = microsegment + 1 == ends.size();
        var crossing = atJoin ? arrival(from, to, entry.marker(), sample.from().grounded() && sample.to().grounded(),
            sample.to().grounded()) : endpoint(from, to, start, ends.get(microsegment), false);
        var finish = crossing == null ? to : crossing;
        if (!entry.proof().contains(from) || !entry.proof().contains(finish)) return loseContinuity();

        var floor = atJoin && crossing != null ? entry.marker().point().position() : null;
        boolean supported = floor != null || finish.equals(to) && sample.to().grounded();
        var result = verified(movement.verify(from, finish, TraversalType.WALK, span.physical().geometry().portals(), supported, floor));
        if (result != null) return result;
        trace(sample, finish, supported);
        if (crossing != null) advanceMicrosegment(microsegment + 1 == span.endMicrosegment());
        return State.TRACKING;
    }

    private void advanceMicrosegment(boolean finalMicrosegment) {
        if (finalMicrosegment) {
            sourceSegment = Math.incrementExact(sourceSegment);
            started = false;
        } else {
            microsegment++;
        }
    }

    // Minecraft resolves vertical motion before horizontal motion, so an auto-step leaves the direct chord.
    private Observation stepped(Observation sample) {
        var from = sample.from().feet();
        var to = sample.to().feet();
        if (from.y == to.y || to.y - from.y > STEP_HEIGHT || from.x == to.x && from.z == to.z) return sample;
        var corner = new Pose(new Vec3(from.x, to.y, from.z), false);
        pending.removeFirst();
        pending.addFirst(new Observation(corner, sample.to()));
        pending.addFirst(new Observation(sample.from(), corner));
        return pending.getFirst();
    }

    private void trace(Observation sample, Vec3 finish, boolean supported) {
        traced = new Pose(finish, supported);
        pending.removeFirst();
        if (!finish.equals(sample.to().feet())) pending.addFirst(new Observation(traced, sample.to()));
        else retreated = false;
    }

    private State verified(Verification verification) {
        return switch (verification) {
            case PENDING -> State.WAITING_FOR_GEOMETRY;
            case BLOCKED -> State.BLOCKED;
            case PERMITTED -> null;
        };
    }

    private State loseContinuity() {
        reattach = true;
        pending.clear();
        return State.REATTACH;
    }

    // A corner cut can enter a short microsegment beyond its end; a retreat must consume its sample before skipping again.
    private static Vec3 endpoint(Vec3 from, Vec3 to, Vec3 start, Vec3 end, boolean passed) {
        var direction = end.subtract(start);
        double before = from.subtract(end).dot(direction);
        double after = to.subtract(end).dot(direction);
        if (direction.lengthSqr() == 0) return to.equals(end) ? to : null;
        if (before >= 0 && after >= 0 && (before == 0 || passed)) return from;
        return before < 0 && after >= 0 ? from.lerp(to, -before / (after - before)) : null;
    }

    private static Vec3 retreat(Vec3 from, Vec3 to, Vec3 start, Vec3 end) {
        var direction = end.subtract(start);
        double before = from.subtract(start).dot(direction);
        double after = to.subtract(start).dot(direction);
        return before >= 0 && after < 0 ? from.lerp(to, before / (before - after)) : null;
    }

    private static Vec3 arrival(Vec3 from, Vec3 to, RoadIndex.Point expected, boolean groundedSweep, boolean groundedEnd) {
        var anchor = expected.point().position();
        var gate = expected.gate();
        if (groundedSweep && from.y == to.y && Math.abs(from.y - anchor.y) <= gate.verticalTolerance()) {
            var delta = to.subtract(from);
            double distance = delta.horizontalDistanceSqr();
            if (distance > 0) {
                double nearest = ((anchor.x - from.x) * delta.x + (anchor.z - from.z) * delta.z) / distance;
                var pose = from.lerp(to, Math.clamp(nearest, 0, 1));
                if (inside(pose, anchor, gate)) return pose;
            }
        }
        return groundedEnd && inside(to, anchor, gate) ? to : null;
    }

    private static boolean inside(Vec3 pose, Vec3 anchor, RoadIndex.NodeGate gate) {
        return Math.abs(pose.y - anchor.y) <= gate.verticalTolerance()
            && pose.subtract(anchor).horizontalDistanceSqr() <= gate.horizontalRadius() * gate.horizontalRadius();
    }
}
