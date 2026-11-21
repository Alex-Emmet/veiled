package net.methanium.veiled.client.boundary;

import net.methanium.veiled.position.boundary.CompiledMovementPlan;

// Wall quads keyed by the accepted plan, texture scale and visible vertical window; rebuilt during extraction, never while drawing.
final class BoundaryMeshCache {
    private static final double WINDOW_STEP = 8;
    static final int FLOATS_PER_VERTEX = 7, FLOATS_PER_QUAD = 4 * FLOATS_PER_VERTEX;

    // Never mutated after construction: origin-relative position, UV and far distance per vertex, four vertices per wall.
    record Mesh(double originX, double originY, double originZ, float[] vertices) {
        int quads() { return vertices.length / FLOATS_PER_QUAD; }
    }

    private CompiledMovementPlan plan;
    private double scale;
    private BoundaryContour contour;
    private double low, high;
    private Mesh mesh;

    // The window follows the body so an unbounded wall stays finite; UVs stay anchored to world coordinates.
    Mesh mesh(CompiledMovementPlan plan, double worldUnitsPerRepeat, double bodyMinY, double bodyMaxY, double extent) {
        if (plan != this.plan || worldUnitsPerRepeat != scale) {
            contour = BoundaryContour.of(plan, worldUnitsPerRepeat);
            this.plan = plan;
            scale = worldUnitsPerRepeat;
            mesh = null;
        }
        double low = Math.max(contour.minY(), Math.floor((bodyMinY - extent) / WINDOW_STEP) * WINDOW_STEP);
        double high = Math.min(contour.maxY(), Math.ceil((bodyMaxY + extent) / WINDOW_STEP) * WINDOW_STEP);
        if (!(low < high) || contour.walls().isEmpty()) return null;
        if (mesh == null || low != this.low || high != this.high) {
            mesh = build(low, high);
            this.low = low;
            this.high = high;
        }
        return mesh;
    }

    private Mesh build(double low, double high) {
        var walls = contour.walls();
        // Subtract in double precision near the walls, so the floats stay small.
        double originX = Math.floor(walls.getFirst().ax()), originZ = Math.floor(walls.getFirst().az());
        float top = (float) (high - low);
        float vLow = BoundaryContour.verticalUv(low, 0, scale), vHigh = BoundaryContour.verticalUv(high, 0, scale);
        var vertices = new float[walls.size() * FLOATS_PER_QUAD];
        int index = 0;
        for (var wall : walls) {
            float ax = (float) (wall.ax() - originX), az = (float) (wall.az() - originZ);
            float bx = (float) (wall.bx() - originX), bz = (float) (wall.bz() - originZ);
            float far = wall.farDistance(), fade = wall.heightFade();
            for (float value : new float[] {ax, 0, az, wall.u0(), vLow, far, fade, bx, 0, bz, wall.u1(), vLow, far, fade,
                    bx, top, bz, wall.u1(), vHigh, far, fade, ax, top, az, wall.u0(), vHigh, far, fade}) vertices[index++] = value;
        }
        return new Mesh(originX, low, originZ, vertices);
    }
}
