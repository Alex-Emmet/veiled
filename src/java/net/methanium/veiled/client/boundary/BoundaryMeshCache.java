package net.methanium.veiled.client.boundary;

import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.BoundaryRenderIndex.Window;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.world.phys.AABB;

// Wall quads keyed by the accepted plan, texture scale and visible vertical window; rebuilt during extraction, never while drawing.
final class BoundaryMeshCache {
    private static final double WINDOW_STEP = 8;
    private static final ThreadPoolExecutor WINDOW_READS = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), Thread.ofVirtual().name("veiled-boundary-window-", 0).factory());
    static final int FLOATS_PER_VERTEX = 7, FLOATS_PER_QUAD = 4 * FLOATS_PER_VERTEX;

    // Never mutated after construction: origin-relative position, UV and far distance per vertex, four vertices per wall.
    record Mesh(double originX, double originY, double originZ, float[] vertices) {
        int quads() { return vertices.length / FLOATS_PER_QUAD; }
    }

    private record Read(Window window, Future<List<BoundaryContour.Wall>> walls) {}

    private CompiledMovementPlan plan;
    private BoundaryRenderIndex index;
    private double scale;
    private BoundaryContour legacyContour;
    private Read pending;
    private Window resident;
    private List<BoundaryContour.Wall> walls = List.of();
    private double low, high;
    private Mesh mesh;

    // The window follows the body so an unbounded wall stays finite; UVs stay anchored to world coordinates.
    Mesh mesh(CompiledMovementPlan plan, BoundaryRenderIndex index, double worldUnitsPerRepeat, AABB body, double extent) {
        if (BoundaryGeometryContract.V2.equals(plan.contract()) && index == null) return null;
        if (plan != this.plan || index != this.index || worldUnitsPerRepeat != scale) {
            clear();
            this.plan = plan;
            this.index = index;
            scale = worldUnitsPerRepeat;
            if (index == null) legacyContour = BoundaryContour.of(plan, scale);
        }
        double minY = index == null ? legacyContour.minY() : index.minY();
        double maxY = index == null ? legacyContour.maxY() : index.maxY();
        double low = Math.max(minY, snapDown(body.minY - extent));
        double high = Math.min(maxY, snapUp(body.maxY + extent));
        if (!(low < high)) return null;

        double x, z;
        if (index != null) {
            var visible = new Window(body.minX - extent, body.minZ - extent, body.maxX + extent, body.maxZ + extent);
            updateWindow(index, visible, worldUnitsPerRepeat);
            if (resident == null || !resident.overlaps(visible) || walls.isEmpty()) return null;
            x = resident.minX();
            z = resident.minZ();
        } else {
            walls = legacyContour.walls();
            if (walls.isEmpty()) return null;
            x = walls.getFirst().ax();
            z = walls.getFirst().az();
        }
        if (mesh == null || low != this.low || high != this.high) mesh = build(walls, low, high, x, z);
        this.low = low;
        this.high = high;
        return mesh.quads() == 0 ? null : mesh;
    }

    private void updateWindow(BoundaryRenderIndex index, Window visible, double scale) {
        if (pending != null && !pending.window().overlaps(visible)) cancelRead();
        if (pending != null && pending.walls().isDone()) {
            try {
                walls = pending.walls().get();
                resident = pending.window();
                mesh = null;
            } catch (ExecutionException failure) {
                Veiled.LOGGER.error("Could not read boundary render window", failure.getCause());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                pending = null;
            }
        }
        if (pending == null && (resident == null || !resident.covers(visible))) {
            var window = new Window(snapDown(visible.minX()), snapDown(visible.minZ()), snapUp(visible.maxX()), snapUp(visible.maxZ()));
            try {
                pending = new Read(window, WINDOW_READS.submit(() -> index.read(window, scale)));
            } catch (RejectedExecutionException ignored) {
                // A retiring read can still occupy the worker. The next frame can retry.
            }
        }
    }

    void clear() {
        cancelRead();
        plan = null;
        index = null;
        legacyContour = null;
        resident = null;
        walls = List.of();
        mesh = null;
    }

    private void cancelRead() {
        if (pending == null) return;
        pending.walls().cancel(true);
        WINDOW_READS.purge();
        pending = null;
    }

    private static double snapDown(double value) { return Math.floor(value / WINDOW_STEP) * WINDOW_STEP; }

    private static double snapUp(double value) { return Math.ceil(value / WINDOW_STEP) * WINDOW_STEP; }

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
