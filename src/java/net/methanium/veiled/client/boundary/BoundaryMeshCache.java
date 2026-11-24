package net.methanium.veiled.client.boundary;

import java.util.List;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.world.phys.AABB;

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
    private double low, high, x0, z0, x1, z1;
    private Mesh mesh;

    // The window follows the body so an unbounded wall stays finite; UVs stay anchored to world coordinates.
    Mesh mesh(CompiledMovementPlan plan, BoundaryRenderIndex index, double worldUnitsPerRepeat, AABB body, double extent) {
        if (BoundaryGeometryContract.V2.equals(plan.contract()) && index == null) return null;
        if (plan != this.plan || worldUnitsPerRepeat != scale) {
            contour = index == null ? BoundaryContour.of(plan, worldUnitsPerRepeat) : index.contour();
            this.plan = plan;
            scale = worldUnitsPerRepeat;
            mesh = null;
        }
        double low = Math.max(contour.minY(), Math.floor((body.minY - extent) / WINDOW_STEP) * WINDOW_STEP);
        double high = Math.min(contour.maxY(), Math.ceil((body.maxY + extent) / WINDOW_STEP) * WINDOW_STEP);
        if (!(low < high) || contour.walls().isEmpty()) return null;
        if (index == null) {
            if (mesh == null || low != this.low || high != this.high)
                mesh = build(contour.walls(), low, high, contour.walls().getFirst().ax(), contour.walls().getFirst().az());
        } else {
            double x0 = Math.floor((body.minX - extent) / WINDOW_STEP) * WINDOW_STEP;
            double z0 = Math.floor((body.minZ - extent) / WINDOW_STEP) * WINDOW_STEP;
            double x1 = Math.ceil((body.maxX + extent) / WINDOW_STEP) * WINDOW_STEP;
            double z1 = Math.ceil((body.maxZ + extent) / WINDOW_STEP) * WINDOW_STEP;
            if (mesh == null || low != this.low || high != this.high
                    || x0 != this.x0 || z0 != this.z0 || x1 != this.x1 || z1 != this.z1) {
                var walls = index.query(x0, z0, x1, z1);
                mesh = build(walls, low, high, x0, z0);
                this.x0 = x0;
                this.z0 = z0;
                this.x1 = x1;
                this.z1 = z1;
            }
        }
        this.low = low;
        this.high = high;
        return mesh.quads() == 0 ? null : mesh;
    }

    private Mesh build(List<BoundaryContour.Wall> walls, double low, double high, double x, double z) {
        // Subtract in double precision near the walls, so the floats stay small.
        double originX = Math.floor(x), originZ = Math.floor(z);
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
