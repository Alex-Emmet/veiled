package net.methanium.veiled.infrastructure.navigation.display;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Turns any path into straight legs between its corners. Waypoints equal to a kept point stay corners.
 * Call {@link #advance} with a stride budget until it returns true.
 */
public final class DisplayRouteBuilder {
    // Stairs and slabs whose treads are at most this long form one flight.
    private static final double TREAD_LENGTH = 1.5;
    // A steeper walking segment than a step is a ledge.
    private static final double STEP_HEIGHT = .6;
    private static final double DOOR_SAMPLE_SPACING = .25;
    private static final double SAME_CORNER_DISTANCE = .75;
    private static final double KEPT_LINE_DISTANCE = 2.01;
    private static final double KEPT_LINE_HEIGHT = 1.25;
    private static final int TIGHTEN_PASSES = 3;
    // Strict paths follow a half-block grid, so a diagonal wavers this far around its straight line.
    private static final double GRID_NOISE = .5;

    /** Waypoints joined by checked shortcuts, or by one unchecked original leg when the tolerance is zero. */
    private record Section(int from, int to, TraversalType traversal, double tolerance) {}
    private record Leg(Vec3 from, Vec3 to, double tolerance) {}
    private record Draft(List<Integer> waypoints, List<Section> legs) {}

    private static final class OutOfStrides extends RuntimeException {
        OutOfStrides() { super(null, null, false, false); }
    }

    private final NavigationRoute path;
    private final List<Vec3> points;
    private final Set<Vec3> kept;
    private final DisplayTerrain terrain;
    private final DisplayRoute previous;
    private final Set<BlockPos> pathDoors = new HashSet<>();
    private final Map<Leg, LegWalk> walks = new HashMap<>();
    private List<Section> sections;
    private final TreeSet<Integer> anchors = new TreeSet<>();
    private final double[] along;
    private int doorSegment, doorSample;
    private double doorEntry = -1;
    private int strides;
    private DisplayRoute result;

    /** {@code previous} is the route shown until now, or null. Its corners are kept if this path leads to them. */
    public DisplayRouteBuilder(NavigationRoute path, Set<Vec3> kept, DisplayTerrain terrain, DisplayRoute previous) {
        this.path = path;
        this.kept = Set.copyOf(kept);
        this.terrain = terrain;
        this.previous = previous;
        points = path.waypoints();
        along = new double[points.size()];
    }

    /** The waypoints where a path turns sideways. Keeping them stops shortcuts from leaving the path. */
    public static Set<Vec3> turns(NavigationRoute path) {
        var points = path.waypoints();
        var turns = new HashSet<Vec3>();
        var spans = new ArrayDeque<int[]>();
        if (points.size() > 2) spans.push(new int[] {0, points.size() - 1});
        while (!spans.isEmpty()) {
            var span = spans.pop();
            var from = points.get(span[0]).horizontal();
            var line = points.get(span[1]).horizontal().subtract(from);
            double farthest = GRID_NOISE;
            int turn = -1;
            for (int i = span[0] + 1; i < span[1]; i++) {
                var offset = points.get(i).horizontal().subtract(from);
                double along = line.lengthSqr() < 1e-9 ? 0 : Math.clamp(offset.dot(line) / line.lengthSqr(), 0, 1);
                double deviation = offset.distanceTo(line.scale(along));
                if (deviation <= farthest) continue;
                farthest = deviation;
                turn = i;
            }
            if (turn < 0) continue;
            turns.add(points.get(turn));
            spans.push(new int[] {span[0], turn});
            spans.push(new int[] {turn, span[1]});
        }
        return turns;
    }

    public DisplayRoute result() { return result; }

    public boolean advance(int strideBudget) {
        if (result != null) return true;
        strides = strideBudget;
        try {
            if (sections == null) {
                findDoors();
                sections = sections();
            }
            result = build();
        } catch (OutOfStrides pause) {
            // Finished walks are remembered, so the next call repeats the same decisions and resumes here.
            return false;
        }
        walks.clear();
        return true;
    }

    private DisplayRoute build() {
        if (points.isEmpty()) return new DisplayRoute(path, 0, List.of());
        var waypoints = new ArrayList<Integer>(List.of(0));
        var legs = new ArrayList<Section>();
        for (var section : sections) {
            for (int waypoint : corners(section)) {
                if (points.get(waypoint).equals(points.get(waypoints.getLast()))) continue;
                waypoints.add(waypoint);
                legs.add(section);
            }
        }
        var draft = new Draft(waypoints, legs);
        var retained = retain(draft);
        return retained != null ? retained
            : display(draft, waypoints.stream().map(points::get).toList(), 0, 0);
    }

    private DisplayRoute display(Draft draft, List<Vec3> corners, double startDistance, double joined) {
        var stations = new ArrayList<Double>(points.size());
        double from = startDistance + joined;
        double corner = startDistance;
        for (int leg = 0, waypoint = 0; leg < draft.legs().size(); leg++) {
            corner += corners.get(leg).distanceTo(corners.get(leg + 1));
            int first = draft.waypoints().get(leg), last = draft.waypoints().get(leg + 1);
            double length = 0, travelled = 0;
            for (int i = first; i < last; i++) length += path.segmentVector(i).length();
            for (; waypoint < last; waypoint++) {
                if (waypoint > first) travelled += path.segmentVector(waypoint - 1).length();
                stations.add(from + (corner - from) * travelled / length);
            }
            from = corner;
        }
        while (stations.size() < points.size()) stations.add(from);
        return new DisplayRoute(new NavigationRoute(corners, draft.legs().stream().map(Section::traversal).toList()),
            startDistance, stations);
    }

    // Corners after the section start, chosen as far apart as the terrain allows.
    private List<Integer> corners(Section section) {
        if (section.tolerance() == 0) return List.of(section.to());
        var corners = new ArrayList<Integer>(List.of(section.from()));
        while (corners.getLast() < section.to()) corners.add(farthest(corners.getLast(), section));
        boolean changed = true;
        for (int pass = 0; changed && pass < TIGHTEN_PASSES; pass++) changed = tighten(corners, section);
        return corners.subList(1, corners.size());
    }

    private int farthest(int from, Section section) {
        int blocked = section.to();
        if (clear(from, blocked, section)) return blocked;
        int reached = from + 1;
        for (int step = 2; from + step < blocked; step *= 2) {
            if (clear(from, from + step, section)) reached = from + step;
            else blocked = from + step;
        }
        while (blocked - reached > 1) {
            int middle = (reached + blocked) >>> 1;
            if (clear(from, middle, section)) reached = middle;
            else blocked = middle;
        }
        return reached;
    }

    // The farthest visible waypoint can lie past the obstacle that caused the bend, so pull each bend back against it.
    private boolean tighten(List<Integer> corners, Section section) {
        boolean changed = false;
        for (int i = 1; i < corners.size() - 1; i++) {
            int before = corners.get(i - 1), after = corners.get(i + 1);
            if (clear(before, after, section)) {
                corners.remove(i--);
                changed = true;
                continue;
            }
            int corner = corners.get(i);
            for (int direction : new int[] {-1, 1}) {
                for (int step = 8; step > 0; step /= 2) {
                    for (int next = corner + direction * step; next > before && next < after
                            && detour(before, next, after) < detour(before, corner, after) - 1e-3
                            && clear(before, next, section) && clear(next, after, section); next += direction * step) corner = next;
                }
            }
            changed |= corners.set(i, corner) != corner;
        }
        return changed;
    }

    private double detour(int before, int corner, int after) {
        return points.get(before).distanceTo(points.get(corner)) + points.get(corner).distanceTo(points.get(after));
    }

    private boolean clear(int from, int to, Section section) {
        return to == from + 1 || clear(points.get(from), points.get(to), section.tolerance());
    }

    private boolean clear(Vec3 from, Vec3 to, double tolerance) {
        var walk = walks.computeIfAbsent(new Leg(from, to, tolerance), leg -> {
            spendStride();
            return new LegWalk(terrain, pathDoors, from, to, tolerance);
        });
        while (walk.state() == LegWalk.State.WALKING) {
            spendStride();
            walk.stride();
        }
        return walk.state() == LegWalk.State.CLEAR;
    }

    private void spendStride() {
        if (strides-- <= 0) throw new OutOfStrides();
    }

    private DisplayRoute retain(Draft draft) {
        if (previous == null || draft.legs().isEmpty()) return null;
        var shown = previous.route();
        var origin = points.get(draft.waypoints().getFirst());
        int leg = -1, matched = 0;
        Vec3 join = null;
        for (int i = 0; i < shown.segments().size(); i++) {
            var from = shown.waypoints().get(i);
            var span = shown.segmentVector(i);
            var projection = from.add(span.scale(Math.clamp(origin.subtract(from).dot(span) / span.lengthSqr(), 0, 1)));
            if (origin.subtract(projection).horizontalDistance() > KEPT_LINE_DISTANCE
                    || Math.abs(origin.y - projection.y) > KEPT_LINE_HEIGHT) continue;
            int count = sharedCorners(draft, i);
            if (count < matched || count == 0
                    || count == matched && origin.distanceToSqr(projection) >= origin.distanceToSqr(join)) continue;
            leg = i;
            matched = count;
            join = projection;
        }

        for (int count = matched; count > 0; count--) {
            var corners = new ArrayList<>(shown.waypoints().subList(leg, leg + count + 1));
            draft.waypoints().stream().skip(count + 1).map(points::get).forEach(corners::add);
            if (keeps(draft, corners, join, count))
                return display(draft, corners, previous.legStart(leg), corners.getFirst().distanceTo(join));
        }
        return null;
    }

    private int sharedCorners(Draft draft, int leg) {
        var shown = previous.route();
        int count = 0;
        while (count < draft.legs().size() && leg + count < shown.segments().size()
                && shown.segments().get(leg + count) == draft.legs().get(count).traversal()
                && matchesCorner(draft, count, shown.waypoints().get(leg + count + 1))) count++;
        return count;
    }

    private boolean matchesCorner(Draft draft, int leg, Vec3 shown) {
        int waypoint = draft.waypoints().get(leg + 1);
        var next = points.get(waypoint);
        boolean exact = waypoint == draft.legs().get(leg).to() || waypoint == draft.waypoints().getLast()
            || anchors.contains(waypoint) || kept.contains(next);
        return exact ? shown.equals(next) : shown.distanceTo(next) <= SAME_CORNER_DISTANCE;
    }

    // Kept corners can differ slightly from the new ones, so check every leg that touches a moved corner.
    private boolean keeps(Draft draft, List<Vec3> corners, Vec3 join, int count) {
        for (int i = 0; i <= count && i < draft.legs().size(); i++) {
            var from = i == 0 ? join : corners.get(i);
            var to = corners.get(i + 1);
            if (i > 0 && from.equals(to)) return false;
            var section = draft.legs().get(i);
            boolean sameStart = from.distanceToSqr(points.get(draft.waypoints().get(i))) < 1e-6;
            if (sameStart && to.equals(points.get(draft.waypoints().get(i + 1)))) continue;
            if (section.tolerance() == 0 || !clear(from, to, section.tolerance())) return false;
        }
        return true;
    }

    private List<Section> sections() {
        for (int i = 1; i < points.size() - 1; i++) if (kept.contains(points.get(i))) anchors.add(i);

        var sections = new ArrayList<Section>();
        for (int start = 0; start < points.size() - 1; ) {
            var traversal = path.segments().get(start);
            int end = start + 1;
            if (walkable(start)) {
                while (end < points.size() - 1 && walkable(end)) end++;
                addWalk(start, end, anchors, sections);
            } else {
                while (traversal == TraversalType.CLIMB && end < points.size() - 1 && !anchors.contains(end)
                    && path.segments().get(end) == traversal && straight(end)) end++;
                sections.add(new Section(start, end, traversal, 0));
            }
            start = end;
        }
        return sections;
    }

    private void findDoors() {
        for (; doorSegment < points.size() - 1; doorSegment++, doorSample = 0) {
            int i = doorSegment;
            double length = path.segmentVector(i).length();
            int samples = Math.max(1, (int) Math.ceil(length / DOOR_SAMPLE_SPACING));
            for (; doorSample <= samples; doorSample++) {
                spendStride();
                double fraction = doorSample / (double) samples;
                var feet = points.get(i).lerp(points.get(i + 1), fraction);
                AABB body = LegWalk.bodyBounds(feet);
                if (!terrain.world().loaded(body)) {
                    anchors.add(i);
                    anchors.add(i + 1);
                    doorEntry = -1;
                    break;
                }
                for (var cell : BlockPos.betweenClosed(body)) if (terrain.doors().test(cell)) pathDoors.add(cell.immutable());
                var cell = BlockPos.containing(feet);
                boolean inside = pathDoors.contains(cell) || pathDoors.contains(cell.above());
                double distance = along[i] + length * fraction;
                if (inside && doorEntry < 0) doorEntry = distance;
                else if (!inside && doorEntry >= 0) {
                    anchors.add(nearest(along, i, (doorEntry + distance) / 2, along[i] + length));
                    doorEntry = -1;
                }
            }
            along[i + 1] = along[i] + length;
        }
    }

    private static int nearest(double[] along, int segment, double distance, double end) {
        int best = end - distance < distance - along[segment] ? segment + 1 : segment;
        while (best > 0 && best <= segment && distance - along[best - 1] < along[best] - distance) best--;
        return best;
    }

    private void addWalk(int from, int to, TreeSet<Integer> anchors, List<Section> sections) {
        for (int start = from; start < to; ) {
            int riser = start;
            while (riser < to && !rises(riser)) riser++;
            if (riser > start) addProfile(start, riser, LegWalk.LEVEL, anchors, sections);
            if (riser == to) return;

            int last = riser;
            double tread = 0, step = 0;
            for (int i = riser; i < to && tread <= TREAD_LENGTH; i++) {
                double run = path.segmentVector(i).horizontalDistance();
                if (!rises(i)) {
                    tread += run;
                    continue;
                }
                if (rise(i) * rise(riser) < 0) break;
                if (run <= 1) step = Math.max(step, Math.abs(rise(i)));
                tread = 0;
                last = i;
            }
            addProfile(riser, last + 1, LegWalk.LEVEL + step, anchors, sections);
            start = last + 1;
        }
    }

    // Splits where the height leaves the straight line between both ends, which is where the slope changes.
    private void addProfile(int from, int to, double tolerance, TreeSet<Integer> anchors, List<Section> sections) {
        double length = 0, travelled = 0, farthest = tolerance;
        for (int i = from; i < to; i++) length += path.segmentVector(i).horizontalDistance();
        int split = -1;
        double start = points.get(from).y, height = points.get(to).y - start;
        for (int i = from + 1; i < to && length > 0; i++) {
            travelled += path.segmentVector(i - 1).horizontalDistance();
            double deviation = Math.abs(points.get(i).y - start - height * travelled / length);
            if (deviation > farthest) {
                farthest = deviation;
                split = i;
            }
        }
        if (split >= 0) {
            addProfile(from, split, tolerance, anchors, sections);
            addProfile(split, to, tolerance, anchors, sections);
            return;
        }
        for (int anchor : anchors.subSet(from, false, to, false)) {
            sections.add(new Section(from, anchor, TraversalType.WALK, tolerance));
            from = anchor;
        }
        sections.add(new Section(from, to, TraversalType.WALK, tolerance));
    }

    private double rise(int segment) { return path.segmentVector(segment).y; }

    private boolean rises(int segment) { return Math.abs(rise(segment)) > LegWalk.LEVEL; }

    private boolean walkable(int segment) {
        double rise = Math.abs(rise(segment));
        return path.segments().get(segment) == TraversalType.WALK
            && (rise <= STEP_HEIGHT || rise <= path.segmentVector(segment).horizontalDistance() + 1e-6);
    }

    private boolean straight(int waypoint) {
        var before = path.segmentVector(waypoint - 1);
        var after = path.segmentVector(waypoint);
        return before.cross(after).lengthSqr() < 1e-9 && before.dot(after) >= 0;
    }
}
