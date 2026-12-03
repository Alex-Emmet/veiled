package net.methanium.veiled.position.boundary;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class BoundaryCompilerTest {
    private final BoundaryCompiler compiler = new BoundaryCompiler();

    @Test
    void circleHasCanonicalContourAndBoundedError() {
        double radius = 32;
        var area = new CircularPlayArea(20_000_000, -20_000_000, radius);
        var first = compiler.compile(volume("map", area));
        var second = new BoundaryCompiler().compile(volume("map", area));
        assertEquals(new BoundaryVector(area.centerX(), area.centerZ()), first.origin());
        assertEquals(first.contour(), second.contour());
        var firstPlanes = BoundaryShape.circle(area, BoundaryGeometryContract.V1).planes();
        assertEquals(firstPlanes, BoundaryShape.circle(area, BoundaryGeometryContract.V1).planes());

        for (int i = 0; i < first.contour().size(); i++) {
            var vertex = first.contour().get(i);
            var next = first.contour().get((i + 1) % first.contour().size());
            var plane = firstPlanes.get(i);
            assertEquals(radius, Math.hypot(vertex.x(), vertex.z()), 1e-12);
            assertEquals(1, plane.normal().squared(), 1e-14);
            assertEquals(plane.offset(), plane.normal().dot(vertex), 1e-12);
            assertEquals(plane.offset(), plane.normal().dot(next), 1e-12);
            assertTrue(radius - plane.offset() <= BoundaryGeometryContract.V1.maxCircleInwardError());
        }
        assertEquals(new BoundaryVector(radius, 0), first.contour().getFirst());
    }

    @Test
    void circleClearanceUsesFullBody() {
        var plan = compiler.compile(List.of(volume("circle", new CircularPlayArea(0, 0, 1))));
        var fits = new BoundaryBox(-0.3, -0.3, 0.3, 0.3);
        var tooWide = new BoundaryBox(-0.8, -0.8, 0.8, 0.8);
        assertTrue(plan.contains(fits));
        assertDoesNotThrow(() -> plan.requirePlacement(fits));
        assertFalse(plan.contains(tooWide));
        assertThrows(IllegalArgumentException.class, () -> plan.requirePlacement(tooWide));
    }

    @Test
    void analyticCircleHandlesLargeRadiusAndUsesTheFarthestCorner() {
        var analytic = new BoundaryCompiler(BoundaryGeometryContract.V2);
        var volume = volume("large", new CircularPlayArea(0, 0, 30_000));
        var plan = analytic.compile(List.of(volume));
        var touching = new BoundaryBox(-10_000, -10_000, 18_000, 24_000);
        assertTrue(plan.contains(touching));
        assertThrows(IllegalArgumentException.class, () -> plan.requirePlacement(touching));
        assertFalse(plan.contains(touching.moved(new BoundaryVector(1, 0))));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(volume));
    }

    @Test
    void analyticCircleSweepStopsAtTheFirstMovingCorner() {
        var analytic = new BoundaryCompiler(BoundaryGeometryContract.V2);
        var plan = analytic.compile(List.of(volume("circle", new CircularPlayArea(0, 0, 5))));
        var start = new BoundaryBox(-1, -3, 1, 3);
        assertTrue(plan.canTraverse(start, new BoundaryVector(2.99, 0)));
        assertFalse(plan.canTraverse(start, new BoundaryVector(3.01, 0)));

        var move = plan.slide(start, new BoundaryVector(6, 0));
        assertEquals(3, move.delta().x(), 2e-7);
        assertEquals(0, move.delta().z(), 0);
        assertEquals(2, move.contacts().size());
        assertTrue(plan.contains(start.moved(move.delta())));
    }

    @Test
    void analyticCircleRejectsStraightTangentMovementFromContact() {
        var plan = new BoundaryCompiler(BoundaryGeometryContract.V2)
            .compile(List.of(volume("circle", new CircularPlayArea(0, 0, 5))));
        var touching = new BoundaryBox(2, 3, 3, 4);
        var tangent = new BoundaryVector(4, -3);

        assertTrue(plan.canTraverse(touching, BoundaryVector.ZERO));
        assertFalse(plan.canTraverse(touching, tangent));
        var held = plan.slide(touching, tangent);
        assertEquals(BoundaryVector.ZERO, held.delta());
        assertTrue(plan.contains(touching.moved(held.delta())));
        assertTrue(plan.canTraverse(touching, new BoundaryVector(-1, -1)));
    }

    @Test
    void indexedPolygonRejectsBodyOverlapAndCrossingAConcaveNotch() {
        var contract = new BoundaryGeometryContract(2, BoundaryLimits.MAX_CIRCLE_INWARD_ERROR,
            BoundaryLimits.MAX_CIRCLE_SIDES, 1, BoundaryLimits.CONTACT_SKIN, BoundaryLimits.MAX_CONTACT_ITERATIONS);
        var polygon = volume("notch", notch(4));
        var indexed = new BoundaryCompiler(contract).compile(List.of(polygon));
        var legacy = compiler.compile(List.of(polygon));

        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                var body = new BoundaryBox(x, z, x + 1.5, z + 1);
                assertEquals(legacy.contains(body), indexed.contains(body));
            }
        }
        assertFalse(indexed.contains(new BoundaryBox(3, 2, 7, 5)));
        var start = new BoundaryBox(1, 4, 2, 5);
        var crossing = new BoundaryVector(6, 0);
        assertTrue(indexed.contains(start.moved(crossing)));
        assertFalse(indexed.canTraverse(start, crossing));
        assertEquals(legacy.slide(start, crossing), indexed.slide(start, crossing));
    }

    @Test
    void rejectsCircleAndPolygonOverBudget() {
        var limited = new BoundaryCompiler(new BoundaryGeometryContract(1, 1.0 / 1024, 3, 2, 1e-7, 16));
        assertThrows(IllegalArgumentException.class,
            () -> limited.compile(volume("circle", new CircularPlayArea(0, 0, 10))));
        assertThrows(IllegalArgumentException.class, () -> limited.compile(volume("notch", notch(4))));
        assertThrows(IllegalArgumentException.class,
            () -> compiler.compile(volume("huge", new CircularPlayArea(0, 0, 1e12))));
    }

    @Test
    void rejectsAggregateBudgetsAndInvalidTranslatedBounds() {
        var large = new CircularPlayArea(0, 0, 700);
        assertDoesNotThrow(() -> compiler.compile(volume("large", large)));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(IntStream.range(0, 3)
            .mapToObj(i -> volume("circle-" + i, large)).toList()));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(IntStream.range(0, 9)
            .mapToObj(i -> volume("notch-" + i, notch(4))).toList()));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(volume("overflow",
            new CircularPlayArea(Double.MAX_VALUE, 0, Double.MAX_VALUE))));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(volume("collapsed",
            new CircularPlayArea(1e16, 1e16, 0.1))));
    }

    @Test
    void aNotchCanEnterTheBodyEvenWhenItsCornersAreLegal() {
        var notch = notch(4);
        var compiled = compiler.compile(volume("notch", notch));
        assertEquals(8, compiled.contour().size());
        assertEquals(List.of(new BoundaryBox(4, 3, 6, 10)),
            BoundaryShape.polygon(notch, BoundaryGeometryContract.V1).forbidden());
        for (double x : new double[] {3, 7}) {
            for (double z : new double[] {2, 5}) {
                assertTrue(notch.contains(x, z));
            }
        }
        assertFalse(compiled.contains(new BoundaryBox(3, 2, 7, 5)));
        assertTrue(compiled.contains(new BoundaryBox(3, 3, 4, 5)));
        assertTrue(compiled.contains(new BoundaryBox(1, 1, 9, 3)));
    }

    @Test
    void touchingWallsIsLegalButHasNoPositivePlacementClearance() {
        var plan = compiler.compile(List.of(volume("rect", new RectangleArea(0, 0, 2, 2))));
        var touching = new BoundaryBox(0, 0, 2, 2);
        assertTrue(plan.contains(touching));
        assertThrows(IllegalArgumentException.class, () -> plan.requirePlacement(touching));
    }

    @Test
    void preparedPolygonPreservesTheIndexOrderAndCollisionQueries() throws Exception {
        var polygon = new PolygonArea(List.of(
            new MapPoint(0, 0), new MapPoint(20, 0), new MapPoint(20, 10), new MapPoint(16, 10),
            new MapPoint(16, 6), new MapPoint(14, 6), new MapPoint(14, 10), new MapPoint(12, 10),
            new MapPoint(12, 3), new MapPoint(8, 3), new MapPoint(8, 10), new MapPoint(5, 10),
            new MapPoint(5, 5), new MapPoint(3, 5), new MapPoint(3, 10), new MapPoint(0, 10)));
        var source = volume("notches", polygon.translated(-100, 200));
        var contract = BoundaryGeometryContract.V2;
        var compiled = BoundaryCompiler.forContract(contract).compile(source);
        var bytes = new ByteArrayOutputStream();
        PreparedBoundaryPolygon.write(new DataOutputStream(bytes), compiled);
        var restored = PreparedBoundaryPolygon.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),
            source, contract, () -> {});
        assertTrue(PreparedBoundaryPolygon.equivalent(compiled, restored));
        assertEquals(compiled.estimatedBytes(), restored.estimatedBytes());
        var originalIndex = ((BoundaryIndexedPolygon) compiled.shape()).outside();
        var restoredIndex = ((BoundaryIndexedPolygon) restored.shape()).outside();
        assertEquals(3, originalIndex.orderedLeaves().size());
        assertEquals(originalIndex.querySweep(0, 0, 20, 10), restoredIndex.querySweep(0, 0, 20, 10));

        for (int x = -100; x < -80; x++) {
            for (int z = 200; z < 210; z++) {
                var body = new BoundaryBox(x, z, x + 0.75, z + 0.75);
                assertEquals(compiled.contains(body), restored.contains(body));
                assertEquals(compiled.hasPlacementClearance(body), restored.hasPlacementClearance(body));
                if (compiled.contains(body)) {
                    var delta = new BoundaryVector(8, 4);
                    assertEquals(compiled.firstHit(body, delta), restored.firstHit(body, delta));
                }
            }
        }
    }

    static PolygonArea notch(double left) {
        double right = left + 2;
        return new PolygonArea(List.of(new MapPoint(0, 0), new MapPoint(100, 0), new MapPoint(100, 10),
            new MapPoint(right, 10), new MapPoint(right, 3), new MapPoint(left, 3),
            new MapPoint(left, 10), new MapPoint(0, 10)));
    }

    static BoundaryVolume volume(String id, PlayArea geometry) {
        return new BoundaryVolume(id, BoundaryReason.MAP, geometry, new VerticalPolicy.Unbounded());
    }
}
