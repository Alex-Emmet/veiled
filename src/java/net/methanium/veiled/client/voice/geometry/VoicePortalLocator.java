package net.methanium.veiled.client.voice.geometry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;

public final class VoicePortalLocator {
    private VoicePortalLocator() {}

    /** Retain verified door-plane crossings before string pulling removes voxel steps. */
    public static List<Vec3> insertOpenings(VoiceGeometrySnapshot scene, List<Vec3> route) {
        return insertOpenings(scene, route, AcousticListeningProfile.PARTICIPANT);
    }

    public static List<Vec3> insertOpenings(VoiceGeometrySnapshot scene, List<Vec3> route, AcousticListeningProfile profile) {
        var result = new ArrayList<Vec3>();
        result.add(route.getFirst());
        for (int i = 1; i < route.size(); i++) {
            Vec3 a = route.get(i - 1), b = route.get(i);
            var crossings = new ArrayList<Vec3>();
            for (var opening : scene.openings()) {
                var cell = opening.cell();
                double start = opening.xPlane() ? a.x : a.z;
                double end = opening.xPlane() ? b.x : b.z;
                double plane = (opening.xPlane() ? cell.getX() : cell.getZ()) + 0.5;
                if (Math.abs(end - start) < 1.0e-9) continue;
                double t = (plane - start) / (end - start);
                if (t <= 1.0e-6 || t > 1) continue;
                Vec3 crossing = a.lerp(b, t);
                double lateral = opening.xPlane() ? crossing.z - cell.getZ() : crossing.x - cell.getX();
                if (lateral <= 0 || lateral >= 1 || crossing.y <= cell.getY() || crossing.y >= cell.getY() + 1) continue;
                if (AcousticVisibility.segment(scene, crossing, crossing, profile).visibility() == AcousticVisibility.Visibility.CLEAR)
                    crossings.add(crossing);
            }
            crossings.sort(Comparator.comparingDouble(a::distanceToSqr));
            for (var point : crossings) if (result.getLast().distanceToSqr(point) > 1.0e-10) result.add(point);
            if (result.getLast().distanceToSqr(b) > 1.0e-10) result.add(b);
        }
        return result;
    }

    public static boolean atOpening(VoiceGeometrySnapshot scene, Vec3 point) {
        return openingAt(scene, point) != null;
    }

    private static VoiceGeometrySnapshot.Opening openingAt(VoiceGeometrySnapshot scene, Vec3 point) {
        for (var opening : scene.openings()) {
            if (contains(opening, point)) return opening;
        }
        return null;
    }

    static boolean contains(VoiceGeometrySnapshot.Opening opening, Vec3 point) {
        var cell = opening.cell();
        double normal = opening.xPlane() ? point.x - cell.getX() : point.z - cell.getZ();
        double lateral = opening.xPlane() ? point.z - cell.getZ() : point.x - cell.getX();
        return Math.abs(normal - 0.5) < 1.0e-5 && lateral > 0 && lateral < 1
            && point.y > cell.getY() && point.y < cell.getY() + 1;
    }

    public static Vec3 apparentSource(VoiceGeometrySnapshot scene, List<Vec3> path) {
        return apparentSource(scene, path, AcousticListeningProfile.PARTICIPANT);
    }

    public static Vec3 apparentSource(VoiceGeometrySnapshot scene, List<Vec3> path, AcousticListeningProfile profile) {
        Vec3 listener = path.getLast();
        for (int i = path.size() - 2; i > 0; i--) {
            Vec3 point = path.get(i);
            var opening = openingAt(scene, point);
            if (opening != null) {
                Vec3 arrival = path.get(i + 1).subtract(point);
                double direction = opening.xPlane() ? arrival.x : arrival.z;
                if (Math.abs(direction) < 1.0e-6) continue;
                for (double offset = 0.53; offset <= 1.03; offset += 0.05) {
                    Vec3 nearSide = opening.xPlane()
                        ? point.add(Math.copySign(offset, direction), 0, 0)
                        : point.add(0, 0, Math.copySign(offset, direction));
                    if (AcousticVisibility.segment(scene, point, nearSide, profile).visibility() == AcousticVisibility.Visibility.CLEAR
                            && AcousticVisibility.segment(scene, nearSide, listener, profile).visibility() == AcousticVisibility.Visibility.CLEAR)
                        return nearSide;
                }
            }
        }
        for (int i = 1; i < path.size() - 1; i++) {
            if (AcousticVisibility.segment(scene, path.get(i), listener, profile).visibility() == AcousticVisibility.Visibility.CLEAR) return path.get(i);
        }
        return path.get(path.size() - 2);
    }
}
