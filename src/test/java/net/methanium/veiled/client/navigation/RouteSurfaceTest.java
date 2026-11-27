package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class RouteSurfaceTest {
    @Test
    void diagonalAndShortPlanarBendsHaveBoundedDisjointBevels() {
        var points = List.of(new Vec3(0, 0, 0), new Vec3(2, 0, 2),
            new Vec3(2, 0, 2.07), new Vec3(4, 0, 2.07));
        var mesh = build(points);
        assertEquals(0, mesh.diagnostics().pinchedJoins());
        assertEquals(2, mesh.sections().stream().filter(section -> section.start() == section.end()).count());
        assertWaypointsRetained(mesh, points);
        assertDisjoint(mesh);
    }

    @Test
    void headingChangesAcrossGradeAndClimbPreservePositions() {
        var points = List.of(new Vec3(-2, 0, 0), new Vec3(0, 0, 0),
            new Vec3(2, 1, 0), new Vec3(2, 4, 0), new Vec3(4, 4, 0));
        var route = new NavigationRoute(points, List.of(TraversalType.WALK, TraversalType.WALK,
            TraversalType.CLIMB, TraversalType.WALK));
        var mesh = RouteSurface.build(route, 37, RouteSurface.HALF_WIDTH);
        assertEquals(0, mesh.diagnostics().pinchedJoins());
        assertEquals(39 + Math.sqrt(5) + 1.5, mesh.distance(2, .5), 1e-12);
        assertWaypointsRetained(mesh, points);
        assertDisjoint(mesh);
    }

    @Test
    void foldTrimsBothBodiesAndRetainsTheJoinAcrossWindows() {
        var turn = Vec3.ZERO;
        var end = new Vec3(0, 0, 2);
        var points = List.of(new Vec3(-2, -1, 0), turn, end);
        var mesh = build(points);
        assertEquals(1, mesh.diagnostics().foldedJoins());
        assertEquals(0, mesh.diagnostics().pinchedJoins());
        assertWaypointsRetained(mesh, points);
        assertDisjoint(mesh);
        assertSourceCoverage(mesh, points.size() - 1);

        var continued = RouteSurface.build(new NavigationRoute(List.of(turn, end)),
            mesh.distance(1, 0), RouteSurface.HALF_WIDTH, mesh.before(1));
        var old = mesh.sections().stream().filter(section -> section.sourceSegment() == 1).findFirst().orElseThrow();
        var next = continued.sections().getFirst();
        assertEquals(old.bounds(), next.bounds());
        assertEquals(old.start(), next.start());
        assertEquals(old.end(), next.end());
        assertSourceCoverage(continued, 1);
    }

    @Test
    void supportedLadderExitEndsWithBothEdgesOnTheWalkingPlane() {
        var exit = new Vec3(0, 3, 2);
        var route = new NavigationRoute(List.of(Vec3.ZERO, new Vec3(0, 3, 0), exit),
            List.of(TraversalType.CLIMB, TraversalType.WALK));
        var mesh = RouteSurface.build(route, 0, RouteSurface.HALF_WIDTH);
        var section = mesh.sections().getLast();
        var edges = new HashSet<Float>();
        assertEquals(5, section.end());

        for (int i = section.firstIndex(); i < section.firstIndex() + section.indexCount(); i++) {
            var vertex = mesh.vertices().get(mesh.index(i));
            if (vertex.distance() != section.end() - section.start()) continue;
            assertEquals(exit.y + RouteSurface.LIFT, worldPosition(mesh, section, i).y, 1e-12);
            edges.add(vertex.across());
        }

        assertTrue(edges.contains(0f));
        assertTrue(edges.contains(1f));
    }

    @Test
    void tinyAndCoincidentSegmentsKeepTheirOriginalProgressCoordinates() {
        var start = new Vec3(5, 3, 5);
        var shortStep = new Vec3(5 + 1e-9, 3, 5);
        var end = new Vec3(8, 3, 5);
        var mesh = RouteSurface.build(new NavigationRoute(List.of(start, start, shortStep, end)), 120, .16);
        assertEquals(120, mesh.distance(0, .5), 0);
        assertEquals(120 + shortStep.distanceTo(start) * .5, mesh.distance(1, .5), 1e-12);
        assertEquals(123, mesh.distance(3, 0), 1e-12);
        assertEquals(120 + shortStep.distanceTo(start), mesh.sections().getFirst().start(), 1e-12);
    }

    @Test
    void exactRetraceKeepsTwoProgressIntervalsAndAnExplicitCusp() {
        var start = new Vec3(2, 0, 0);
        var end = new Vec3(4, 0, 0);
        var mesh = build(List.of(start, end, start));
        assertEquals(1, mesh.diagnostics().pinchedJoins());
        assertEquals(2, mesh.sections().size());
        assertEquals(1, mesh.distance(0, .5));
        assertEquals(3, mesh.distance(1, .5));
        var returning = mesh.sections().getLast();
        assertEquals(4, mesh.visibleFrom(returning, 0));
        assertEquals(3, mesh.visibleFrom(returning, 1));
        assertEquals(2, mesh.visibleFrom(returning, 2));
        assertWaypointsRetained(mesh, List.of(start, end));
    }

    @Test
    void consecutiveCuspsRetainPositiveWidthInteriorsAndSourceCoverage() {
        var points = List.of(Vec3.ZERO, new Vec3(2, 0, 0),
            new Vec3(.1, 0, .1), new Vec3(2, 0, .2));
        var mesh = build(points);
        assertEquals(2, mesh.diagnostics().pinchedJoins());
        assertDisjoint(mesh);
        assertSourceCoverage(mesh, points.size() - 1);
    }

    private static void assertSourceCoverage(RouteSurface.Mesh mesh, int segments) {
        for (int segment = 0; segment < segments; segment++) {
            double covered = 0;
            for (var section : mesh.sections()) {
                if (section.sourceSegment() != segment || section.sourceStart() == section.sourceEnd()) continue;
                assertEquals(covered, section.sourceStart(), 1e-12);
                assertTrue(section.indexCount() > 0);
                assertEquals(mesh.distance(segment, section.sourceStart()), section.start(), 1e-12);
                assertEquals(mesh.distance(segment, section.sourceEnd()), section.end(), 1e-12);
                covered = section.sourceEnd();
            }
            assertEquals(1, covered, 1e-12);
        }
    }

    @Test
    void crossingSourceIntervalsAreRejectedInsteadOfSilentlyOmitted() {
        assertThrows(IllegalArgumentException.class, () -> build(List.of(
            new Vec3(-1, 0, -1), new Vec3(1, 0, 1), new Vec3(-1, 0, 1), new Vec3(1, 0, -1))));
    }

    @Test
    void seededTurnsAndPitchChangesProduceFiniteContainedTriangleVertices() {
        var random = new Random(37);
        for (int run = 0; run < 200; run++) {
            var points = new ArrayList<Vec3>();
            points.add(new Vec3(29_999_000, 70, 29_999_000));
            for (int i = 0; i < 6; i++) {
                double angle = random.nextDouble() * Math.PI * 2;
                double step = random.nextDouble(.01, 2);
                var delta = new Vec3(Math.cos(angle) * step, random.nextDouble(-.4, .4), Math.sin(angle) * step);
                points.add(points.getLast().add(delta));
            }
            var mesh = build(points);
            assertFalse(mesh.sections().isEmpty());
            for (var section : mesh.sections()) {
                for (int i = section.firstIndex(); i < section.firstIndex() + section.indexCount(); i++) {
                    var v = mesh.vertices().get(mesh.index(i));
                    var world = v.position().add(section.origin());
                    assertTrue(Double.isFinite(v.distance()) && v.distance() >= 0);
                    assertTrue(section.bounds().inflate(1e-8).contains(world));
                    assertTrue(v.across() >= 0 && v.across() <= 1);
                }
            }
        }
    }

    @Test
    void triangleValidationRejectsCoplanarOverlapAndFoldContactBeyondSharedVertex() {
        var a = SurfaceTriangle.of(Vec3.ZERO, new Vec3(3, 0, 0), new Vec3(0, 0, 3));
        var partial = SurfaceTriangle.of(Vec3.ZERO, new Vec3(3, 0, 1), new Vec3(1, 0, 3));
        var overlap = SurfaceTriangle.of(Vec3.ZERO, new Vec3(2, 1, 1), new Vec3(2, -1, 1));
        var seam = SurfaceTriangle.of(Vec3.ZERO, new Vec3(3, 0, 0), new Vec3(0, 1, 0));
        assertTrue(a.intersectsOutsideSharedEdge(partial));
        assertTrue(a.intersectsOutsideSharedEdge(overlap));
        assertFalse(a.intersectsOutsideSharedEdge(seam));
    }

    @Test
    void ringUsesAClosedUnitCircleWithPairedRadialVerticesAndIndexedTriangles() {
        var vertices = DestinationRing.VERTICES;
        assertEquals(2 * (DestinationRing.SIDES + 1), vertices.size());
        assertEquals(vertices.getFirst().position(), vertices.getLast().position());
        assertEquals(0, vertices.getFirst().distance());
        assertEquals(1, vertices.getLast().distance());
        for (int i = 0; i < vertices.size(); i += 2) {
            assertEquals(1, vertices.get(i).position().length(), 1e-12);
            assertEquals(0, vertices.get(i).across());
            assertEquals(1, vertices.get(i + 1).across());
            assertEquals(vertices.get(i).position(), vertices.get(i + 1).position());
        }
        for (int i = 0; i < DestinationRing.SIDES * 6; i++) {
            int index = DestinationRing.index(i);
            assertTrue(index >= 0 && index < vertices.size());
        }
    }

    private static RouteSurface.Mesh build(List<Vec3> points) {
        return RouteSurface.build(new NavigationRoute(points), 0, RouteSurface.HALF_WIDTH);
    }

    private static void assertWaypointsRetained(RouteSurface.Mesh mesh, List<Vec3> waypoints) {
        for (var waypoint : waypoints) {
            var raised = waypoint.add(0, RouteSurface.LIFT, 0);
            assertTrue(mesh.sections().stream().anyMatch(section -> {
                for (int i = section.firstIndex(); i < section.firstIndex() + section.indexCount(); i++) {
                    var vertex = mesh.vertices().get(mesh.index(i));
                    if (vertex.across() == .5f && vertex.position().add(section.origin()).distanceToSqr(raised) < 1e-20)
                        return true;
                }
                return false;
            }));
        }
    }

    private static void assertDisjoint(RouteSurface.Mesh mesh) {
        var triangles = new ArrayList<SurfaceTriangle>();
        for (var section : mesh.sections()) {
            for (int i = section.firstIndex(); i < section.firstIndex() + section.indexCount(); i += 3) {
                var a = worldPosition(mesh, section, i);
                var b = worldPosition(mesh, section, i + 1);
                var c = worldPosition(mesh, section, i + 2);
                var triangle = SurfaceTriangle.of(a, b, c);
                for (var previous : triangles) assertFalse(triangle.intersectsOutsideSharedEdge(previous),
                    () -> "Overlapping triangles: " + triangle.points() + " and " + previous.points());
                triangles.add(triangle);
            }
        }
    }

    private static Vec3 worldPosition(RouteSurface.Mesh mesh, RouteSurface.Section section, int index) {
        return mesh.vertices().get(mesh.index(index)).position().add(section.origin());
    }
}
