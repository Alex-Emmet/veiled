package net.methanium.veiled.client.boundary;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundaryVector;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import org.junit.jupiter.api.Test;

class BoundaryContourTest {
    private final BoundaryCompiler compiler = new BoundaryCompiler();

    @Test
    void closedLoopUsesWholeRepeatsAlongTheCanonicalEdges() {
        var contour = BoundaryContour.of(plan(volume("map", new RectangleArea(0, 0, 10, 4))), 3);
        var walls = contour.walls();
        assertEquals(4, walls.size());
        assertEquals(0, walls.getFirst().u0());
        // Perimeter 28 at three blocks per repeat rounds to nine repeats, closing the seam.
        assertEquals(9, walls.getLast().u1(), 1e-6);
        for (int i = 1; i < walls.size(); i++) assertEquals(walls.get(i - 1).u1(), walls.get(i).u0(), 1e-6);
        assertEquals(Double.NEGATIVE_INFINITY, contour.minY());
        assertEquals(Double.POSITIVE_INFINITY, contour.maxY());
    }

    @Test
    void circleWallsAreTheCompiledPolygonEdges() {
        var plan = plan(volume("map", new CircularPlayArea(5, -3, 8)));
        var volume = plan.volumes().getFirst();
        var walls = BoundaryContour.of(plan, 2).walls();
        assertEquals(volume.contour().size(), walls.size());
        for (int i = 0; i < walls.size(); i++) {
            var vertex = volume.contour().get(i);
            assertEquals(volume.origin().x() + vertex.x(), walls.get(i).ax(), 1e-9);
            assertEquals(volume.origin().z() + vertex.z(), walls.get(i).az(), 1e-9);
        }
    }

    @Test
    void outerWallsUnreachableInsideASmallerRestrictionAreOmitted() {
        var walls = BoundaryContour.of(plan(volume("map", new CircularPlayArea(0, 0, 30)),
            volume("seat", new RectangleArea(-1, -1, 1, 1))), 2).walls();
        assertEquals(4, walls.size());
        for (var wall : walls) assertTrue(Math.abs(wall.ax()) <= 1 && Math.abs(wall.az()) <= 1);
    }

    @Test
    void clippedEdgesKeepTheirSourceContourLength() {
        var walls = BoundaryContour.of(plan(volume("a", new RectangleArea(0, 0, 10, 10)),
            volume("b", new RectangleArea(5, -5, 15, 5))), 1).walls();
        // The bottom edge of a runs from x = 0 to 10; only x = 5..10 lies inside b, at contour length 5..10.
        var bottom = walls.stream().filter(wall -> wall.az() == 0 && wall.bz() == 0 && wall.ax() < wall.bx()).findFirst().orElseThrow();
        assertEquals(5, bottom.ax(), 1e-9);
        assertEquals(10, bottom.bx(), 1e-9);
        assertEquals(5, bottom.u0(), 1e-6);
        assertEquals(10, bottom.u1(), 1e-6);
        // The intersection is the square 5..10 by 0..5, with one wall piece per side.
        assertEquals(4, walls.size());
        assertEquals(20, walls.stream().mapToDouble(wall -> Math.hypot(wall.bx() - wall.ax(), wall.bz() - wall.az())).sum(), 1e-9);
    }

    @Test
    void coincidentFacesAreDrawnOnce() {
        var walls = BoundaryContour.of(plan(volume("map", new RectangleArea(0, 0, 4, 4)),
            volume("meeting", new RectangleArea(0, 0, 4, 4))), 1).walls();
        assertEquals(4, walls.size());
    }

    @Test
    void concaveRestrictionSplitsAnEdgeIntoSeveralPieces() {
        // A U shape whose notch crosses the rectangle's top edge.
        var notch = new PolygonArea(List.of(new MapPoint(0, 0), new MapPoint(9, 0), new MapPoint(9, 9), new MapPoint(6, 9),
            new MapPoint(6, 3), new MapPoint(3, 3), new MapPoint(3, 9), new MapPoint(0, 9)));
        var walls = BoundaryContour.of(plan(volume("notch", notch), volume("rect", new RectangleArea(-1, 1, 10, 5))), 1).walls();
        var top = walls.stream().filter(wall -> wall.az() == 5 && wall.bz() == 5).toList();
        assertEquals(2, top.size());
    }

    @Test
    void solidBandsBoundTheWallHeight() {
        var plan = plan(new BoundaryVolume("map", BoundaryReason.MAP, new RectangleArea(0, 0, 4, 4), new VerticalPolicy.SolidBand(60, 90)),
            new BoundaryVolume("seat", BoundaryReason.SEAT, new RectangleArea(1, 1, 3, 3), new VerticalPolicy.SolidBand(64, 70)));
        var contour = BoundaryContour.of(plan, 1);
        assertEquals(64, contour.minY());
        assertEquals(70, contour.maxY());
    }

    @Test
    void textureScaleChangesOnlyUvsNeverTheWallOrCollider() {
        var plan = plan(volume("map", new CircularPlayArea(0, 0, 12)));
        var body = new BoundaryBox(10, -0.3, 10.6, 0.3);
        var before = plan.slide(body, new BoundaryVector(2, 0.5));
        var fine = BoundaryContour.of(plan, 0.5).walls();
        var coarse = BoundaryContour.of(plan, 8).walls();
        assertEquals(fine.size(), coarse.size());
        for (int i = 0; i < fine.size(); i++) {
            assertEquals(fine.get(i).ax(), coarse.get(i).ax());
            assertEquals(fine.get(i).bz(), coarse.get(i).bz());
        }
        assertNotEquals(fine.getLast().u1(), coarse.getLast().u1());
        assertEquals(before, plan.slide(body, new BoundaryVector(2, 0.5)));
    }

    @Test
    void invalidTextureScaleIsRejectedBeforeMeshCreation() {
        var plan = plan(volume("map", new RectangleArea(0, 0, 4, 4)));
        assertThrows(IllegalArgumentException.class, () -> BoundaryContour.of(plan, 0));
        assertThrows(IllegalArgumentException.class, () -> BoundaryContour.of(plan, Double.NaN));
    }

    @Test
    void uvHelpersStayAnchoredToWorldCoordinates() {
        assertEquals(2.5f, BoundaryContour.horizontalUv(5, 20, 10));
        assertEquals(-1.5f, BoundaryContour.verticalUv(61, 64, 2));
    }

    @Test
    void indexedWindowsMatchExactClippingOfDisjointCoincidentConcaveAndCurvedSources() {
        var notch = new PolygonArea(List.of(new MapPoint(0, 0), new MapPoint(9, 0), new MapPoint(9, 9), new MapPoint(6, 9),
            new MapPoint(6, 3), new MapPoint(3, 3), new MapPoint(3, 9), new MapPoint(0, 9)));
        var square = volume("a", new RectangleArea(0, 0, 9, 5));
        var fixtures = List.of(
            List.of(square, volume("b", notch), volume("c", new CircularPlayArea(4, 2, 4))),
            List.of(square, volume("b", square.geometry())),
            List.of(square, volume("b", new RectangleArea(20, 20, 30, 30))),
            List.of(volume("a", new CircularPlayArea(29_999_900, 29_999_900, 10)),
                volume("b", new CircularPlayArea(29_999_904, 29_999_904, 10))));
        var indexedCompiler = new BoundaryCompiler(BoundaryGeometryContract.V2);
        for (var volumes : fixtures) {
            var plan = indexedCompiler.compile(volumes);
            var index = BoundaryRenderIndex.build(plan);
            var contour = BoundaryContour.of(plan, 1.5);
            assertEquals(contour.minY(), index.minY());
            assertEquals(contour.maxY(), index.maxY());
            for (double offset : new double[] {0, 29_999_895}) {
                for (int x = -2; x <= 15; x += 2) for (int z = -2; z <= 15; z += 3) {
                    var window = new BoundaryRenderIndex.Window(offset + x, offset + z, offset + x + 3, offset + z + 2);
                    var expected = contour.walls().stream().filter(wall ->
                        Math.max(wall.ax(), wall.bx()) >= window.minX() && Math.min(wall.ax(), wall.bx()) <= window.maxX()
                        && Math.max(wall.az(), wall.bz()) >= window.minZ() && Math.min(wall.az(), wall.bz()) <= window.maxZ()).toList();
                    var actual = index.read(window, 1.5);
                    assertEquals(expected.size(), actual.size());
                    assertEquals(new HashSet<>(expected), new HashSet<>(actual));
                }
            }
        }
    }

    @Test
    void aDenseWindowDoesNotDiscardEdgesFromTheSourceIndex() {
        int teeth = 1050;
        double right = 2 * teeth + 2;
        var points = new ArrayList<>(List.of(new MapPoint(0, 0), new MapPoint(right, 0), new MapPoint(right, 10)));
        for (int tooth = teeth; tooth > 0; tooth--) {
            double x = 2 * tooth;
            points.add(new MapPoint(x, 10));
            points.add(new MapPoint(x, 7));
            points.add(new MapPoint(x - 1, 7));
            points.add(new MapPoint(x - 1, 10));
        }
        points.add(new MapPoint(0, 10));
        var plan = new BoundaryCompiler(BoundaryGeometryContract.V2)
            .compile(List.of(volume("comb", new PolygonArea(points))));
        var index = BoundaryRenderIndex.build(plan);
        assertEquals(4096, index.read(new BoundaryRenderIndex.Window(0, 0, right, 10), 2).size());
        assertEquals(3, index.read(new BoundaryRenderIndex.Window(right - 3.5, 6.5, right - 1.5, 9.5), 2).size());
    }

    private CompiledMovementPlan plan(BoundaryVolume... volumes) {
        return compiler.compile(List.of(volumes));
    }

    private static BoundaryVolume volume(String id, PlayArea area) {
        return new BoundaryVolume(id, BoundaryReason.MAP, area, new VerticalPolicy.Unbounded());
    }
}
