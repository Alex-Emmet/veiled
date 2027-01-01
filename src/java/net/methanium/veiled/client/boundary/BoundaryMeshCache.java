package net.methanium.veiled.client.boundary;

import java.util.ArrayList;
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
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.AABB;

// Wall quads keyed by the accepted plan, texture scale and visible vertical window; rebuilt during extraction, never while drawing.
final class BoundaryMeshCache {
    private static final double WINDOW_STEP = 8;
    private static final ThreadPoolExecutor WINDOW_READS = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), Thread.ofVirtual().name("veiled-boundary-window-", 0).factory());
    static final int FLOATS_PER_VERTEX = 9, FLOATS_PER_QUAD = 4 * FLOATS_PER_VERTEX;

    // Never mutated after construction. Each vertex has an origin-relative position, UV, far distance, flags and the offset
    // from its crease. Flag bit 0 fades upward from the feet; the others are BoundaryFold's.
    record Mesh(double originX, double originY, double originZ, float[] vertices) {
        int quads() { return vertices.length / FLOATS_PER_QUAD; }
    }

    record View(Mesh mesh, List<BoundaryCrossings.Crossing> crossings) {}

    private record Read(Window window, Future<List<BoundaryContour.Wall>> walls) {}

    private CompiledMovementPlan plan;
    private BoundaryRenderIndex index;
    private double scale;
    private BoundaryContour legacyContour;
    private Read pending;
    private Window resident;
    private List<BoundaryContour.Wall> walls = List.of();
    private double low, high;
    private BoundaryFold.Surface fold = BoundaryFold.Surface.EMPTY;
    private List<AABB> foldRegions = List.of();
    private ClientLevel level;
    private Mesh mesh;

    // The window follows the body so an unbounded wall stays finite; UVs stay anchored to world coordinates.
    View view(CompiledMovementPlan plan, BoundaryRenderIndex index, double worldUnitsPerRepeat, AABB body, double extent,
            ClientLevel level, double foldExtent, List<BoundaryCrossings.Segment> line, boolean ring) {
        if (BoundaryGeometryContract.V2.equals(plan.contract()) && index == null) return null;
        if (level != this.level || plan != this.plan || index != this.index || worldUnitsPerRepeat != scale) {
            clear();
            this.level = level;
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
        boolean moved = mesh == null || low != this.low || high != this.high;
        var crossings = BoundaryCrossings.find(walls, line, low, high, ring);
        var regions = foldRegions(body, foldExtent, crossings);
        // Doors and other changed blocks move the fold with them.
        if (moved || !regions.equals(foldRegions) || !fold.matches(level)) {
            double originX = Math.floor(x), originZ = Math.floor(z);
            fold = BoundaryFold.build(level, walls, regions, Math.max(low, minY), Math.min(high, maxY), worldUnitsPerRepeat, originX, low, originZ);
            foldRegions = regions;
            mesh = build(walls, fold.vertices(), low, high, originX, originZ);
        }
        this.low = low;
        this.high = high;
        return mesh.quads() == 0 ? null : new View(mesh, crossings);
    }

    // Whole blocks, so the fold is rebuilt only when the player or a crossing enters another block.
    private static List<AABB> foldRegions(AABB body, double extent, List<BoundaryCrossings.Crossing> crossings) {
        var regions = new ArrayList<AABB>();
        regions.add(blocks(body.inflate(extent)));
        for (var crossing : crossings) regions.add(blocks(AABB.ofSize(crossing.point(), 5, 8, 5)));
        return List.copyOf(regions);
    }

    private static AABB blocks(AABB box) {
        return new AABB(Math.floor(box.minX), Math.floor(box.minY), Math.floor(box.minZ),
            Math.floor(box.maxX), Math.floor(box.maxY), Math.floor(box.maxZ));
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
        level = null;
        plan = null;
        index = null;
        legacyContour = null;
        resident = null;
        walls = List.of();
        fold = BoundaryFold.Surface.EMPTY;
        foldRegions = List.of();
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

    private Mesh build(List<BoundaryContour.Wall> walls, float[] fold, double low, double high, double originX, double originZ) {
        // Subtract in double precision near the walls, so the floats stay small.
        float top = (float) (high - low);
        float vLow = BoundaryContour.verticalUv(low, 0, scale), vHigh = BoundaryContour.verticalUv(high, 0, scale);
        var vertices = new float[walls.size() * FLOATS_PER_QUAD + fold.length];
        int index = 0;
        for (var wall : walls) {
            float ax = (float) (wall.ax() - originX), az = (float) (wall.az() - originZ);
            float bx = (float) (wall.bx() - originX), bz = (float) (wall.bz() - originZ);
            float far = wall.farDistance(), flags = wall.heightFade();
            for (float value : new float[] {ax, 0, az, wall.u0(), vLow, far, flags, 0, 0, bx, 0, bz, wall.u1(), vLow, far, flags, 0, 0,
                    bx, top, bz, wall.u1(), vHigh, far, flags, 0, 0, ax, top, az, wall.u0(), vHigh, far, flags, 0, 0}) vertices[index++] = value;
        }
        System.arraycopy(fold, 0, vertices, index, fold.length);
        return new Mesh(originX, low, originZ, vertices);
    }
}
