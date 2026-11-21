package net.methanium.veiled.position.boundary;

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
        assertEquals(first.planes(), second.planes());

        for (int i = 0; i < first.contour().size(); i++) {
            var vertex = first.contour().get(i);
            var next = first.contour().get((i + 1) % first.contour().size());
            var plane = first.planes().get(i);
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
        assertEquals(List.of(new BoundaryBox(4, 3, 6, 10)), compiled.forbidden());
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
