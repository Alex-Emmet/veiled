package net.methanium.veiled.client.voice.geometry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.minecraft.core.BlockPos;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import static net.methanium.veiled.client.voice.geometry.AcousticVisibility.Visibility.*;

/** Free-space routing only. Server room membership and hearing costs are deliberately absent. */
public final class VoicePathSolver {
    public enum Status { FOUND, BLOCKED, INCOMPLETE }
    public record Result(Status status, VoicePath path, int expandedNodes, long solveNanos, boolean boundaryReached) {}
    private record Node(Vec3 point, double cost, double priority) {}

    public Result solve(VoiceGeometrySnapshot scene, Vec3 speaker, Vec3 listener, int limit,
                        VoicePath previous, double hysteresis) {
        return solve(scene, speaker, listener, limit, previous, hysteresis, AcousticListeningProfile.PARTICIPANT);
    }

    public Result solve(VoiceGeometrySnapshot scene, Vec3 speaker, Vec3 listener, int limit,
            VoicePath previous, double hysteresis, AcousticListeningProfile profile) {
        long started = System.nanoTime();
        var direct = AcousticVisibility.segment(scene, speaker, listener, profile).visibility();
        if (direct == CLEAR) return result(Status.FOUND, path(scene, List.of(speaker, listener), true, profile), 0, started, false);
        if (direct == UNKNOWN) return result(Status.INCOMPLETE, null, 0, started, false);

        var frontier = new PriorityQueue<Node>(Comparator.comparingDouble(Node::priority));
        var distance = new HashMap<Vec3, Double>();
        var predecessor = new HashMap<Vec3, Vec3>();
        var samples = new HashMap<BlockPos, List<Vec3>>();
        frontier.add(new Node(speaker, 0, speaker.distanceTo(listener)));
        distance.put(speaker, 0.0);
        boolean incomplete = false;
        boolean boundaryReached = false;
        int expanded = 0;
        while (!frontier.isEmpty() && expanded < limit && !Thread.currentThread().isInterrupted()) {
            Node current = frontier.poll();
            if (current.cost() > distance.getOrDefault(current.point(), Double.POSITIVE_INFINITY)) continue;
            expanded++;
            if (current.point().distanceToSqr(listener) < 6.25
                    && AcousticVisibility.segment(scene, current.point(), listener, profile).visibility() == CLEAR) {
                var raw = new ArrayList<Vec3>();
                raw.add(listener);
                for (Vec3 p = current.point(); p != null; p = predecessor.get(p)) raw.add(p);
                Collections.reverse(raw);
                VoicePath found = path(scene, simplify(scene, VoicePortalLocator.insertOpenings(scene, raw, profile), profile), false, profile);
                VoicePath retained = revalidate(scene, previous, speaker, listener, profile);
                if (retained != null && retained.pathLength() <= found.pathLength() + hysteresis) found = retained;
                return result(Status.FOUND, found, expanded, started, false);
            }
            BlockPos cell = BlockPos.containing(current.point());
            for (int side = -1; side < 6; side++) {
                BlockPos next = side < 0 ? cell : cell.relative(Direction.values()[side]);
                if (scene.boxes(next.getX(), next.getY(), next.getZ()) == null) {
                    incomplete = true;
                    if (!scene.contains(next)) boundaryReached = true;
                    continue;
                }
                for (Vec3 point : samples.computeIfAbsent(next, pos -> samplePositions(scene, pos, profile))) {
                    if (point.equals(current.point())) continue;
                    double cost = current.cost() + current.point().distanceTo(point);
                    if (cost >= distance.getOrDefault(point, Double.POSITIVE_INFINITY)) continue;
                    var visibility = AcousticVisibility.segment(scene, current.point(), point, profile).visibility();
                    if (visibility == UNKNOWN) incomplete = true;
                    if (visibility != CLEAR) continue;
                    distance.put(point, cost);
                    predecessor.put(point, current.point());
                    frontier.add(new Node(point, cost, cost + point.distanceTo(listener)));
                }
            }
        }
        return result(incomplete || !frontier.isEmpty() ? Status.INCOMPLETE : Status.BLOCKED, null, expanded, started,
            boundaryReached);
    }

    private static Result result(Status status, VoicePath path, int expanded, long started, boolean boundaryReached) {
        return new Result(status, path, expanded, System.nanoTime() - started, boundaryReached);
    }

    public static VoicePath revalidate(VoiceGeometrySnapshot scene, VoicePath previous, Vec3 speaker, Vec3 listener) {
        return revalidate(scene, previous, speaker, listener, AcousticListeningProfile.PARTICIPANT);
    }

    public static VoicePath revalidate(VoiceGeometrySnapshot scene, VoicePath previous, Vec3 speaker, Vec3 listener, AcousticListeningProfile profile) {
        if (previous == null || previous.direct()) return null;
        var points = new ArrayList<>(previous.points());
        points.set(0, speaker);
        points.set(points.size() - 1, listener);
        for (int i = 1; i < points.size(); i++)
            if (AcousticVisibility.segment(scene, points.get(i - 1), points.get(i), profile).visibility() != CLEAR) return null;
        return path(scene, points, false, profile);
    }

    private static VoicePath path(VoiceGeometrySnapshot scene, List<Vec3> points, boolean direct, AcousticListeningProfile profile) {
        double length = 0;
        var crossed = new java.util.HashSet<BlockPos>();
        for (int i = 1; i < points.size(); i++) {
            length += points.get(i - 1).distanceTo(points.get(i));
            crossed.addAll(AcousticVisibility.segment(scene, points.get(i - 1), points.get(i), profile).panels());
        }
        return new VoicePath(direct, points, direct ? points.getFirst() : VoicePortalLocator.apparentSource(scene, points, profile),
            length, 1, routeKey(scene, points, direct), crossed);
    }

    private static String routeKey(VoiceGeometrySnapshot scene, List<Vec3> points, boolean direct) {
        if (direct) return "direct";
        var features = new ArrayList<String>();
        for (int i = 0; i < points.size(); i++) {
            Vec3 point = points.get(i);
            for (var opening : scene.openings()) {
                var cell = opening.cell();
                if (VoicePortalLocator.contains(opening, point)) {
                    String feature = (opening.xPlane() ? "x" : "z") + cell.getX() + "," + cell.getY() + "," + cell.getZ();
                    if (features.isEmpty() || !features.getLast().equals(feature)) features.add(feature);
                }
            }
            if (i > 0 && i < points.size() - 1) {
                int incoming = dominantAxis(point.subtract(points.get(i - 1)));
                int outgoing = dominantAxis(points.get(i + 1).subtract(point));
                if (incoming != outgoing) {
                    var cell = BlockPos.containing(point);
                    String corner = "c" + cell.getX() + "," + cell.getY() + "," + cell.getZ();
                    if (features.isEmpty() || !features.getLast().equals(corner)) features.add(corner);
                }
            }
        }
        return features.isEmpty() ? "unlocalized" : String.join("/", features);
    }

    private static int dominantAxis(Vec3 direction) {
        double x = Math.abs(direction.x), y = Math.abs(direction.y), z = Math.abs(direction.z);
        return x >= y && x >= z ? 0 : y >= z ? 1 : 2;
    }

    public static List<Vec3> simplify(VoiceGeometrySnapshot scene, List<Vec3> raw) {
        return simplify(scene, raw, AcousticListeningProfile.PARTICIPANT);
    }

    public static List<Vec3> simplify(VoiceGeometrySnapshot scene, List<Vec3> raw, AcousticListeningProfile profile) {
        var simplified = new ArrayList<Vec3>();
        int anchor = 0;
        simplified.add(raw.getFirst());
        while (anchor < raw.size() - 1) {
            int stop = raw.size() - 1;
            for (int i = anchor + 1; i < raw.size() - 1; i++) {
                if (VoicePortalLocator.atOpening(scene, raw.get(i))) { stop = i; break; }
            }
            int farthest = anchor + 1;
            for (int i = stop; i > anchor; i--) {
                if (AcousticVisibility.segment(scene, raw.get(anchor), raw.get(i), profile).visibility() == CLEAR) { farthest = i; break; }
            }
            simplified.add(raw.get(farthest));
            anchor = farthest;
        }
        return simplified;
    }

    /** Partition partial-block air into convex boxes. This is not a player navigation clearance test. */
    private static List<Vec3> samplePositions(VoiceGeometrySnapshot scene, BlockPos pos, AcousticListeningProfile profile) {
        List<AABB> free = new ArrayList<>();
        free.add(new AABB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1));
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
            var boxes = scene.boxes(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
            if (boxes == null) continue;
            var panel = scene.panel(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
            for (AABB obstacle : boxes) {
                if (profile.transmitsThroughPortalPanels() && panel != null && panel.boxes().contains(obstacle)) continue;
                var remaining = new ArrayList<AABB>();
                for (AABB space : free) subtract(space, obstacle, remaining);
                free = remaining;
            }
        }
        return free.stream().map(AABB::getCenter).toList();
    }

    private static void subtract(AABB a, AABB b, List<AABB> out) {
        if (!a.intersects(b)) { out.add(a); return; }
        double x0 = Math.max(a.minX, b.minX), x1 = Math.min(a.maxX, b.maxX);
        double y0 = Math.max(a.minY, b.minY), y1 = Math.min(a.maxY, b.maxY);
        double z0 = Math.max(a.minZ, b.minZ), z1 = Math.min(a.maxZ, b.maxZ);
        add(out, a.minX, a.minY, a.minZ, x0, a.maxY, a.maxZ);
        add(out, x1, a.minY, a.minZ, a.maxX, a.maxY, a.maxZ);
        add(out, x0, a.minY, a.minZ, x1, y0, a.maxZ);
        add(out, x0, y1, a.minZ, x1, a.maxY, a.maxZ);
        add(out, x0, y0, a.minZ, x1, y1, z0);
        add(out, x0, y0, z1, x1, y1, a.maxZ);
    }

    private static void add(List<AABB> out, double x0, double y0, double z0, double x1, double y1, double z1) {
        if (x1 - x0 > 1.0e-5 && y1 - y0 > 1.0e-5 && z1 - z0 > 1.0e-5) out.add(new AABB(x0, y0, z0, x1, y1, z1));
    }
}
