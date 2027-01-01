package net.methanium.veiled.client.boundary;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Bends boundary walls onto the terrain they touch. Each wall curves into the block faces it meets, on the side the
 * camera sees, and its pattern fades out along the curve and the surface. Built from block shapes, so every transparency
 * path draws the same geometry.
 */
final class BoundaryFold {
    // Blocks the boundary reaches over a surface, and the radius of the curve that leads there.
    static final double WIDTH = .4, RADIUS = .25;
    private static final int ARC_STEPS = 8, REACH_STEPS = 6;
    // Just inside the block a curve ends on, where the wall is flat again.
    private static final double TUCK = .02;
    private static final double QUARTER = Math.PI / 2;
    private static final Direction[] FACES = Direction.values();
    private static final int MAX_QUADS = 16_384, MAX_JOINTS = 16;
    // Keeps faces above the block surface they cover.
    private static final double LIFT = .004;
    private static final double PROBE = .02, INSET = 1e-3, EPSILON = 1e-6;
    // Faces nearly parallel to a wall have no crease to fold at.
    private static final double MIN_FACING = .2, MAX_MITER = 2;

    record Surface(float[] vertices, Long2ObjectOpenHashMap<BlockState> states) {
        static final Surface EMPTY = new Surface(new float[0], new Long2ObjectOpenHashMap<>());

        boolean matches(BlockGetter level) {
            var at = new BlockPos.MutableBlockPos();
            var entries = states.long2ObjectEntrySet().fastIterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                if (level.getBlockState(at.set(entry.getLongKey())) != entry.getValue()) return false;
            }
            return true;
        }
    }

    private record Corner(long x, long z) {
        static Corner of(double x, double z) { return new Corner(Math.round(x * 1e4), Math.round(z * 1e4)); }
    }

    /** A wall's place and direction, its folding side, and how far its ends shift along it per block away from it. */
    private record Frame(double x, double z, double length, double tangentX, double tangentZ, double nx, double nz,
            double startMiter, double endMiter) {
        double miter(double s) { return startMiter + (endMiter - startMiter) * s / length; }

        Vec3 at(double s, double y, double distance) {
            return new Vec3(x + tangentX * s + nx * distance, y, z + tangentZ * s + nz * distance);
        }
    }

    /**
     * Where a wall meets a block face: a level or upright segment in distance along the wall and height. The face opens
     * toward (ms, my) in the wall's plane and runs {@code slope} blocks along the wall for each block away from it.
     */
    private record Crease(double s0, double y0, double s1, double y1, double ms, double my, double slope, double facing,
            Vec3 normal, Frame frame, double shift, Map<Corner, Double> reaches) {
        double radius() { return RADIUS * facing; }

        Crease shifted(double s) { return new Crease(s0 + s, y0, s1 + s, y1, ms, my, slope, facing, normal, frame, shift + s, reaches); }
    }

    /** A point of the bent wall: its distance from the flat wall, shifts along it, texture shifts, fade and strength. */
    private record Bend(double depth, double slide, double liftS, double liftY, double textureS, double textureY, double fade, double strength) {
        static final Bend NONE = new Bend(0, 0, 0, 0, 0, 0, 0, 1);
    }

    /** Keeps points where the dot product with the normal is at least {@code offset}. */
    private record Plane(double x, double y, double z, double offset) {
        double distance(Vec3 point) { return x * point.x + y * point.y + z * point.z - offset; }
    }

    private final BlockGetter level;
    private final double originX, originY, originZ, low, high, scale;
    private final Long2ObjectOpenHashMap<List<AABB>> shapes = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<BlockState> states = new Long2ObjectOpenHashMap<>();
    private final FloatArrayList vertices = new FloatArrayList();

    private BoundaryContour.Wall wall;
    private double length, tangentX, tangentZ;
    private Plane start, end;
    // Toward the camera's side.
    private double nx, nz;
    private Frame frame;
    private List<Crease> creases = List.of();

    private BoundaryFold(BlockGetter level, double originX, double originY, double originZ, double low, double high, double scale) {
        this.level = level;
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.low = low;
        this.high = high;
        this.scale = scale;
    }

    /**
     * All walls and their folds, in the vertex layout of {@link BoundaryMeshCache} and relative to the given origin. Only
     * blocks in the regions are folded onto. A set bit in {@code sides} puts the fold of that wall on its left.
     */
    static Surface build(BlockGetter level, List<BoundaryContour.Wall> walls, BitSet sides, List<AABB> regions, double low,
            double high, double scale, double originX, double originY, double originZ) {
        var fold = new BoundaryFold(level, originX, originY, originZ, low, high, scale);
        var starts = new HashMap<Corner, Integer>();
        var ends = new HashMap<Corner, Integer>();
        for (int i = 0; i < walls.size(); i++) {
            var wall = walls.get(i);
            starts.put(Corner.of(wall.ax(), wall.az()), i);
            ends.put(Corner.of(wall.bx(), wall.bz()), i);
        }
        int[] before = new int[walls.size()], after = new int[walls.size()];
        var creases = new ArrayList<List<Crease>>();
        for (int i = 0; i < walls.size(); i++) {
            var wall = walls.get(i);
            before[i] = ends.getOrDefault(Corner.of(wall.ax(), wall.az()), -1);
            after[i] = starts.getOrDefault(Corner.of(wall.bx(), wall.bz()), -1);
            fold.creases = new ArrayList<>();
            if (fold.enter(walls, i, before[i], after[i], sides.get(i))) fold.foldOnto(regions);
            creases.add(fold.creases);
        }
        for (int i = 0; i < walls.size(); i++) {
            if (!fold.enter(walls, i, before[i], after[i], sides.get(i))) continue;
            // Curves near a joint continue on the next wall, so both walls bend alike where they meet.
            var near = new ArrayList<>(creases.get(i));
            double offset = 0;
            for (int j = before[i], steps = 0; j >= 0 && j != i && offset > -RADIUS && steps < MAX_JOINTS; j = before[j], steps++) {
                offset -= length(walls.get(j));
                for (var crease : creases.get(j)) near.add(crease.shifted(offset));
            }
            offset = fold.length;
            for (int j = after[i], steps = 0; j >= 0 && j != i && offset < fold.length + RADIUS && steps < MAX_JOINTS; j = after[j], steps++) {
                for (var crease : creases.get(j)) near.add(crease.shifted(offset));
                offset += length(walls.get(j));
            }
            double end = fold.length;
            near.removeIf(crease -> crease.s1 < -RADIUS || crease.s0 > end + RADIUS);
            fold.creases = near;
            fold.bendWall();
        }
        return new Surface(fold.vertices.toFloatArray(), fold.states);
    }

    private static double length(BoundaryContour.Wall wall) { return Math.hypot(wall.bx() - wall.ax(), wall.bz() - wall.az()); }

    private boolean enter(List<BoundaryContour.Wall> walls, int index, int before, int after, boolean left) {
        wall = walls.get(index);
        length = length(wall);
        if (length < EPSILON) return false;
        tangentX = (wall.bx() - wall.ax()) / length;
        tangentZ = (wall.bz() - wall.az()) / length;
        nx = left ? -tangentZ : tangentZ;
        nz = left ? tangentX : -tangentX;
        // Neighboring folds meet on the line that halves their corner.
        start = miter(wall.ax(), wall.az(), before < 0 ? null : walls.get(before), 1);
        end = miter(wall.bx(), wall.bz(), after < 0 ? null : walls.get(after), -1);
        frame = new Frame(wall.ax(), wall.az(), length, tangentX, tangentZ, nx, nz, miterShift(start), miterShift(end));
        return true;
    }

    private double miterShift(Plane plane) {
        return Math.clamp(-(plane.x * nx + plane.z * nz) / (plane.x * tangentX + plane.z * tangentZ), -MAX_MITER, MAX_MITER);
    }

    private Plane miter(double x, double z, BoundaryContour.Wall neighbor, int side) {
        double mx = tangentX, mz = tangentZ;
        if (neighbor != null) {
            double dx = neighbor.bx() - neighbor.ax(), dz = neighbor.bz() - neighbor.az();
            double size = Math.hypot(dx, dz);
            double sumX = tangentX + dx / size, sumZ = tangentZ + dz / size;
            double sum = Math.hypot(sumX, sumZ);
            if (sum > .05) {
                mx = sumX / sum;
                mz = sumZ / sum;
            }
        }
        return new Plane(side * mx, 0, side * mz, side * (mx * x + mz * z));
    }

    private void foldOnto(List<AABB> regions) {
        var at = new BlockPos.MutableBlockPos();
        for (int i = 0; i < regions.size(); i++) {
            var region = regions.get(i);
            int minX = (int) Math.floor(Math.max(region.minX, Math.min(wall.ax(), wall.bx()) - WIDTH));
            int maxX = (int) Math.floor(Math.min(region.maxX, Math.max(wall.ax(), wall.bx()) + WIDTH));
            int minZ = (int) Math.floor(Math.max(region.minZ, Math.min(wall.az(), wall.bz()) - WIDTH));
            int maxZ = (int) Math.floor(Math.min(region.maxZ, Math.max(wall.az(), wall.bz()) + WIDTH));
            int minY = (int) Math.floor(Math.max(region.minY, low - 1)), maxY = (int) Math.floor(Math.min(region.maxY, high + 1));
            for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
                // Half a block's diagonal beyond the fold.
                if (Math.abs(side(x + .5, z + .5)) > WIDTH + .71) continue;
                for (int y = minY; y <= maxY; y++) {
                    if (covered(regions, i, x, y, z)) continue;
                    for (var box : shape(at.set(x, y, z))) for (var face : FACES) {
                        if (vertices.size() >= MAX_QUADS * BoundaryMeshCache.FLOATS_PER_QUAD) return;
                        fold(box, face);
                    }
                }
            }
        }
    }

    private static boolean covered(List<AABB> regions, int before, int x, int y, int z) {
        for (int i = 0; i < before; i++) {
            var region = regions.get(i);
            if (x >= Math.floor(region.minX) && x <= Math.floor(region.maxX) && y >= Math.floor(region.minY)
                && y <= Math.floor(region.maxY) && z >= Math.floor(region.minZ) && z <= Math.floor(region.maxZ)) return true;
        }
        return false;
    }

    private void fold(AABB box, Direction face) {
        var normal = face.getUnitVec3();
        boolean flat = face.getAxis() == Direction.Axis.Y;
        double facing = flat ? 1 : Math.abs(normal.x * tangentX + normal.z * tangentZ);
        if (facing < MIN_FACING) return;

        var polygon = face(box, face);
        if (flat && (polygon.getFirst().y < low || polygon.getFirst().y > high)) return;

        polygon = clip(clip(polygon, start), end);
        if (!flat) polygon = clip(clip(polygon, new Plane(0, 1, 0, low)), new Plane(0, -1, 0, -high));
        double offset = nx * wall.ax() + nz * wall.az();
        var patch = clip(clip(polygon, new Plane(nx, 0, nz, offset)), new Plane(-nx, 0, -nz, -offset - WIDTH));
        if (patch.size() < 3) return;

        var center = Vec3.ZERO;
        for (var point : patch) center = center.add(point.scale(1.0 / patch.size()));
        if (solid(center.add(normal.scale(PROBE)))) return;
        // The face has to reach the wall, or the boundary would jump onto surfaces it never touches.
        double distance = nx * center.x + nz * center.z - offset;
        double slope = flat ? 0 : (-normal.z * tangentX + normal.x * tangentZ) / (-normal.z * nx + normal.x * nz);
        var contact = center.subtract((nx + slope * tangentX) * distance, 0, (nz + slope * tangentZ) * distance);
        // Where the patch itself touches the wall, its edge there decides.
        var edge = patch.stream().filter(point -> touches(point, offset)).toList();
        if (edge.size() > 1) {
            contact = Vec3.ZERO;
            for (var point : edge) contact = contact.add(point.scale(1.0 / edge.size()));
        }
        // At a block-aligned ledge, sample the side that owns the patch.
        contact = contact.lerp(center, EPSILON);
        if (solid(contact.add(normal.scale(PROBE))) || !solid(contact.subtract(normal.scale(PROBE)))) return;

        double ms = flat ? 0 : Math.signum(normal.x * tangentX + normal.z * tangentZ);
        addCrease(patch, offset, new Crease(0, 0, 0, 0, ms, normal.y, slope, facing, normal, frame, 0, new HashMap<>()));
        double radius = RADIUS * facing;
        emit(clip(patch, new Plane(nx, 0, nz, offset + radius)), offset, radius, ms, normal, slope, facing);
    }

    private boolean touches(Vec3 point, double offset) { return nx * point.x + nz * point.z - offset < 1e-5; }

    private void addCrease(List<Vec3> patch, double offset, Crease face) {
        double s0 = Double.POSITIVE_INFINITY, s1 = Double.NEGATIVE_INFINITY, y0 = s0, y1 = s1;
        for (var point : patch) {
            if (!touches(point, offset)) continue;
            double s = along(point);
            s0 = Math.min(s0, s);
            s1 = Math.max(s1, s);
            y0 = Math.min(y0, point.y);
            y1 = Math.max(y1, point.y);
        }
        if (face.ms == 0 ? s1 - s0 < EPSILON : y1 - y0 < EPSILON) return;
        creases.add(new Crease(s0, y0, face.ms == 0 ? s1 : s0, y1, face.ms, face.my, face.slope, face.facing, face.normal, face.frame, 0, face.reaches));
    }

    private void emit(List<Vec3> patch, double offset, double radius, double ms, Vec3 normal, double slope, double facing) {
        double saved = radius * (2 - QUARTER);
        // A convex polygon as quads; the last one repeats its final corner when a triangle is left over.
        for (int i = 1; i < patch.size() - 1; i += 2)
            for (int corner : new int[] {0, i, i + 1, Math.min(i + 2, patch.size() - 1)}) {
                var point = patch.get(corner);
                double distance = Math.max(0, nx * point.x + nz * point.z - offset);
                // Unrolls the wall's pattern over the curve, which is shorter than the corner it cuts.
                double unrolled = distance - saved;
                vertex(point.add(normal.scale(LIFT)), along(point) - slope * distance - ms * unrolled, point.y - normal.y * unrolled,
                    (unrolled + radius) / (WIDTH + radius - saved), facing);
            }
    }

    /** Draws the wall in strips that are fine only where it curves. */
    private void bendWall() {
        var columns = new TreeSet<>(List.of(0.0, length));
        for (var crease : creases) {
            if (crease.ms != 0) addSteps(columns, crease.s0, crease.ms, crease.radius(), 0, length);
            else {
                addStep(columns, crease.s0, 0, length);
                addStep(columns, crease.s1, 0, length);
                // Curves narrow where the surface ends soon.
                if (reach(crease, crease.s0, crease.y0) < RADIUS || reach(crease, crease.s1, crease.y0) < RADIUS)
                    for (int i = 1; i < ARC_STEPS; i++) addStep(columns, crease.s0 + (crease.s1 - crease.s0) * i / ARC_STEPS, 0, length);
            }
        }
        double left = 0;
        for (double right : columns) {
            if (right - left < EPSILON) continue;
            bendColumn(left, right);
            left = right;
        }
    }

    private void bendColumn(double left, double right) {
        var near = new ArrayList<Crease>();
        var rows = new TreeSet<>(List.of(low, high));
        if (vertices.size() < MAX_QUADS * BoundaryMeshCache.FLOATS_PER_QUAD) for (var crease : creases) {
            if (crease.s1 < left - RADIUS || crease.s0 > right + RADIUS) continue;
            near.add(crease);
            if (crease.my != 0) addSteps(rows, crease.y0, crease.my, crease.radius(), low, high);
            else {
                addStep(rows, crease.y0, low, high);
                addStep(rows, crease.y1, low, high);
            }
        }
        double flatFrom = low, bottom = low;
        Bend a = bend(near, left, low), b = bend(near, right, low);
        for (double top : rows) {
            if (top - bottom < EPSILON) continue;
            Bend c = bend(near, right, top), d = bend(near, left, top);
            // Inside a block the wall stays flat, so no bend pushes it back out.
            if ((a.fade > 0 || b.fade > 0 || c.fade > 0 || d.fade > 0) && !solid(frame.at((left + right) / 2, (bottom + top) / 2, INSET))) {
                flat(left, right, flatFrom, bottom);
                wallVertex(left, bottom, a);
                wallVertex(right, bottom, b);
                wallVertex(right, top, c);
                wallVertex(left, top, d);
                flatFrom = top;
            }
            bottom = top;
            a = d;
            b = c;
        }
        flat(left, right, flatFrom, high);
    }

    private void flat(double left, double right, double bottom, double top) {
        if (top - bottom < EPSILON) return;
        wallVertex(left, bottom, Bend.NONE);
        wallVertex(right, bottom, Bend.NONE);
        wallVertex(right, top, Bend.NONE);
        wallVertex(left, top, Bend.NONE);
    }

    private static void addSteps(TreeSet<Double> steps, double from, double direction, double radius, double min, double max) {
        addStep(steps, from - direction * TUCK, min, max);
        for (int i = 0; i <= ARC_STEPS; i++)
            addStep(steps, from + direction * radius * (1 - Math.sin(QUARTER * i / ARC_STEPS)), min, max);
    }

    private static void addStep(TreeSet<Double> steps, double value, double min, double max) {
        if (value > min && value < max) steps.add(value);
    }

    /** Where several curves overlap, the deepest one wins and the others blend in. */
    private Bend bend(List<Crease> near, double s, double y) {
        double depth = 0, total = 0, slide = 0, liftS = 0, liftY = 0, textureS = 0, textureY = 0, fade = 0, strength = 0;
        for (var crease : near) {
            double atS = Math.clamp(s, crease.s0, crease.s1), atY = Math.clamp(y, crease.y0, crease.y1);
            double ds = s - atS, dy = y - atY, distance = Math.hypot(ds, dy);
            double open = ds * crease.ms + dy * crease.my;
            if (distance >= crease.radius() || distance > EPSILON && open < EPSILON * distance) continue;
            // Around the end of a crease the curve turns with the block's edge.
            double directionS = distance > EPSILON ? ds / distance : crease.ms, directionY = distance > EPSILON ? dy / distance : crease.my;
            double radius = crease.radius(), reached = reach(crease, atS, atY);
            double angle = Math.asin(1 - distance / radius), turned = angle / QUARTER;
            double weight = Math.pow(1 - Math.cos(angle), 4) * (distance > EPSILON ? open / distance : 1);
            double arc = radius * QUARTER;
            // Without room for the whole fold, the pattern is gone by the end of the curve.
            double endFade = 1 + (arc / (arc + WIDTH - radius) - 1) * reached / radius;
            total += weight;
            fade += weight * turned * endFade;
            strength += weight * (1 + (crease.facing - 1) * turned);
            if (distance >= reached) continue;

            angle = Math.asin(1 - distance / reached);
            double away = reached * (1 - Math.cos(angle)), shift = reached * (Math.sin(angle) - angle);
            depth = Math.max(depth, away);
            slide += weight * crease.slope * away;
            liftS += weight * LIFT * turned * crease.ms;
            liftY += weight * LIFT * turned * crease.my;
            textureS += weight * directionS * shift;
            textureY += weight * directionY * shift;
        }
        if (total < 1e-30) return Bend.NONE;
        return new Bend(depth, slide / total, liftS / total, liftY / total, textureS / total, textureY / total, fade / total, strength / total);
    }

    /** How far the curve can reach over the face from this point of its crease before the face ends. */
    private double reach(Crease crease, double s, double y) {
        // Just inside the crease, so its ends do not sample the next face.
        if (crease.ms == 0) s = inside(s, crease.s0, crease.s1);
        else y = inside(y, crease.y0, crease.y1);
        double ownS = s - crease.shift, atY = y;
        // Measured from the wall the crease is on, so its neighbors bend alike.
        return crease.reaches.computeIfAbsent(Corner.of(ownS, atY), key -> measureReach(crease, ownS, atY));
    }

    private static double inside(double value, double from, double to) {
        double inset = Math.min(INSET, (to - from) / 2);
        return Math.clamp(value, from + inset, to - inset);
    }

    private double measureReach(Crease crease, double s, double y) {
        double radius = crease.radius(), reached = 0;
        for (int i = 1; i <= REACH_STEPS; i++) {
            double next = radius * i / REACH_STEPS;
            if (supported(crease, s, y, next)) {
                reached = next;
                continue;
            }
            for (int j = 0; j < REACH_STEPS; j++) {
                double middle = (reached + next) / 2;
                if (supported(crease, s, y, middle)) reached = middle;
                else next = middle;
            }
            return reached;
        }
        return radius;
    }

    // A block standing on the face hides the curve by itself.
    private boolean supported(Crease crease, double s, double y, double distance) {
        var point = crease.frame.at(s + (crease.slope + crease.frame.miter(s)) * distance, y, distance);
        return solid(point.subtract(crease.normal.scale(PROBE))) || solid(point.add(crease.normal.scale(PROBE)));
    }

    private double along(Vec3 point) { return (point.x - wall.ax()) * tangentX + (point.z - wall.az()) * tangentZ; }

    private void wallVertex(double s, double y, Bend bend) {
        double miter = bend.depth * frame.miter(s);
        vertex(frame.at(s + miter + bend.slide + bend.liftS, y + bend.liftY, bend.depth),
            s + miter + bend.textureS, y + bend.textureY, bend.fade, bend.strength);
    }

    /** The texture position is a distance along the unrolled wall and a height on it. */
    private void vertex(Vec3 point, double textureS, double textureY, double fade, double strength) {
        vertices.add((float) (point.x - originX));
        vertices.add((float) (point.y - originY));
        vertices.add((float) (point.z - originZ));
        vertices.add((float) (wall.u0() + textureS * (wall.u1() - wall.u0()) / length));
        vertices.add(BoundaryContour.verticalUv(textureY, 0, scale));
        vertices.add(wall.farDistance());
        vertices.add(wall.heightFade());
        vertices.add((float) Math.clamp(fade, 0, 1));
        vertices.add((float) strength);
    }

    private double side(double x, double z) { return (z - wall.az()) * tangentX - (x - wall.ax()) * tangentZ; }

    private boolean solid(Vec3 point) {
        for (var box : shape(BlockPos.containing(point))) if (box.contains(point)) return true;
        return false;
    }

    // Blocks without collision, such as plants, neither catch the fold nor hide it.
    private List<AABB> shape(BlockPos position) {
        long key = position.asLong();
        var shape = shapes.get(key);
        if (shape != null) return shape;
        var state = level.getBlockState(position);
        states.put(key, state);
        if (state.getBlock().hasDynamicShape()) {
            for (var face : FACES) {
                var neighbor = position.relative(face);
                states.put(neighbor.asLong(), level.getBlockState(neighbor));
            }
        }
        if (state.isAir() || state.getCollisionShape(level, position).isEmpty()) shape = List.of();
        else {
            shape = new ArrayList<>();
            for (var box : state.getShape(level, position).toAabbs()) shape.add(box.move(position));
        }
        shapes.put(key, shape);
        return shape;
    }

    private static List<Vec3> face(AABB box, Direction face) {
        return switch (face) {
            case UP, DOWN -> {
                double y = face == Direction.UP ? box.maxY : box.minY;
                yield List.of(new Vec3(box.minX, y, box.minZ), new Vec3(box.maxX, y, box.minZ),
                    new Vec3(box.maxX, y, box.maxZ), new Vec3(box.minX, y, box.maxZ));
            }
            case EAST, WEST -> {
                double x = face == Direction.EAST ? box.maxX : box.minX;
                yield List.of(new Vec3(x, box.minY, box.minZ), new Vec3(x, box.minY, box.maxZ),
                    new Vec3(x, box.maxY, box.maxZ), new Vec3(x, box.maxY, box.minZ));
            }
            case NORTH, SOUTH -> {
                double z = face == Direction.SOUTH ? box.maxZ : box.minZ;
                yield List.of(new Vec3(box.minX, box.minY, z), new Vec3(box.maxX, box.minY, z),
                    new Vec3(box.maxX, box.maxY, z), new Vec3(box.minX, box.maxY, z));
            }
        };
    }

    private static List<Vec3> clip(List<Vec3> polygon, Plane plane) {
        int inside = 0;
        for (var point : polygon) if (plane.distance(point) >= 0) inside++;
        if (inside == 0) return List.of();
        if (inside == polygon.size()) return polygon;
        var kept = new ArrayList<Vec3>(polygon.size() + 1);
        for (int i = 0; i < polygon.size(); i++) {
            var a = polygon.get(i);
            var b = polygon.get((i + 1) % polygon.size());
            double first = plane.distance(a), second = plane.distance(b);
            if (first >= -EPSILON) kept.add(a);
            if (first > EPSILON && second < -EPSILON || first < -EPSILON && second > EPSILON) kept.add(a.lerp(b, first / (first - second)));
        }
        return kept;
    }
}
