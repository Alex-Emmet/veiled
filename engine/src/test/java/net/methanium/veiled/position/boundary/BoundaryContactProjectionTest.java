package net.methanium.veiled.position.boundary;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BoundaryContactProjectionTest {
    @Test
    void subToleranceOutwardMotionLosesOnlyItsOutwardComponent() {
        var wanted = new BoundaryVector(1e-12, 3);
        var normal = new BoundaryVector(1, 0);
        var projected = BoundaryContactProjection.project(wanted, List.of(normal), 1e-7);
        assertEquals(new BoundaryVector(0, 3), projected);
        assertTrue(normal.dot(projected) <= 0);
    }

    @Test
    void projectionRespectsAllActiveNormals() {
        var first = new BoundaryVector(1, 0);
        var second = new BoundaryVector(-0.6, 0.8);
        var wanted = new BoundaryVector(1, 2);
        var normals = List.of(first, second);
        assertEquals(BoundaryVector.ZERO, BoundaryContactProjection.project(wanted, normals, 1e-7));
        assertEquals(BoundaryVector.ZERO, BoundaryContactProjection.project(wanted, normals.reversed(), 1e-7));
    }

    @Test
    void obliqueContactKeepsAFeasibleTangent() {
        var normal = new BoundaryVector(0.6, 0.8);
        var projected = BoundaryContactProjection.project(new BoundaryVector(0, 2), List.of(normal), 1e-7);
        assertEquals(-0.96, projected.x(), 1e-12);
        assertEquals(0.72, projected.z(), 1e-12);
        assertTrue(normal.dot(projected) <= 0);
    }

    @Test
    void nearlyParallelSlideSurvivesRoundingInItsSmallComponent() {
        // A compiled circle edge near the eastern vertex; the tangent's x component is far smaller than the residual.
        var normal = new BoundaryVector(0.9999696151247166, 0.007795436314040567);
        var wanted = new BoundaryVector(0.4999999996124195, 0.4999999996124195);
        var projected = BoundaryContactProjection.project(wanted, List.of(normal), 1e-7);
        assertTrue(normal.dot(projected) <= 0);
        assertEquals(0.496, projected.z(), 1e-3);
    }
}
