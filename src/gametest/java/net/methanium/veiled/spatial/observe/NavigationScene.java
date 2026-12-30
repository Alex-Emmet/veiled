package net.methanium.veiled.spatial.observe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A compact, origin-relative scene: blocks, authored path points and links, and destination markers. */
public record NavigationScene(String name, List<Placement> blocks, Map<String, Point> points, List<Link> links,
        Map<String, Marker> markers, Map<String, Set<BlockPos>> doors) {
    public enum MarkerKind { LOCATION, HOUSE, MEETING_AREA, EXECUTION_SLOT }

    public record Placement(BlockPos local, BlockState state) {}
    public record Point(String name, Vec3 local) {}
    /** Waypoints are optional corridor controls for AUTHORED_REQUIRED; LEGACY_PREFERRED ignores them. */
    public record Link(String from, String to, boolean twoWay, List<Vec3> waypoints) {}
    /** Approaches bind the marker to named points explicitly; an empty list leaves the binding automatic. */
    public record Marker(String name, MarkerKind kind, Vec3 local, double radius, List<String> approaches) {}

    public static Builder builder(String name) { return new Builder(name); }

    public AABB localBounds() {
        var box = new AABB(Vec3.ZERO, Vec3.ZERO);
        boolean first = true;
        var corners = new ArrayList<Vec3>();
        for (var block : blocks) {
            corners.add(Vec3.atLowerCornerOf(block.local()));
            corners.add(Vec3.atLowerCornerOf(block.local()).add(1, 1, 1));
        }
        points.values().forEach(point -> corners.add(point.local()));
        markers.values().forEach(marker -> corners.add(marker.local()));
        for (var corner : corners) {
            box = first ? new AABB(corner, corner) : box.minmax(new AABB(corner, corner));
            first = false;
        }
        return box;
    }

    /** Clears the scene volume and places every block without neighbour updates, so ladders and doors stay put. */
    public void build(ServerLevel level, BlockPos origin) {
        var bounds = localBounds();
        var min = origin.offset((int) Math.floor(bounds.minX) - 2, (int) Math.floor(bounds.minY) - 3, (int) Math.floor(bounds.minZ) - 2);
        var max = origin.offset((int) Math.ceil(bounds.maxX) + 2, (int) Math.ceil(bounds.maxY) + 5, (int) Math.ceil(bounds.maxZ) + 2);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (var pos : BlockPos.betweenClosed(min, max)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), flags);
        for (var block : blocks) level.setBlock(origin.offset(block.local()), block.state(), flags);
    }

    public static final class Builder {
        private final String name;
        private final List<Placement> blocks = new ArrayList<>();
        private final Map<String, Point> points = new LinkedHashMap<>();
        private final List<Link> links = new ArrayList<>();
        private final Map<String, Marker> markers = new LinkedHashMap<>();
        private final Map<String, Set<BlockPos>> doors = new LinkedHashMap<>();

        private Builder(String name) { this.name = name; }

        public Builder fill(int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
            for (var pos : BlockPos.betweenClosed(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                    Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2))) blocks.add(new Placement(pos.immutable(), state));
            return this;
        }

        public Builder fill(int x1, int y1, int z1, int x2, int y2, int z2, Block block) {
            return fill(x1, y1, z1, x2, y2, z2, block.defaultBlockState());
        }

        public Builder clear(int x1, int y1, int z1, int x2, int y2, int z2) { return fill(x1, y1, z1, x2, y2, z2, Blocks.AIR); }

        /** A walkable floor whose surface is at feet height {@code y}. */
        public Builder floor(int x1, int z1, int x2, int z2, int y) { return fill(x1, y - 1, z1, x2, y - 1, z2, Blocks.SMOOTH_STONE); }

        public Builder floor(int x1, int z1, int x2, int z2, int y, Block block) { return fill(x1, y - 1, z1, x2, y - 1, z2, block); }

        /** A full-height obstacle standing on feet height {@code y}. */
        public Builder wall(int x1, int z1, int x2, int z2, int y, int height) {
            return fill(x1, y, z1, x2, y + height - 1, z2, Blocks.STONE_BRICKS);
        }

        /** A straight stair run that rises one block per step toward {@code up}, starting at feet height {@code y}. */
        public Builder stairs(int x, int y, int z, Direction up, int steps, int width) {
            var side = up.getClockWise();
            var state = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, up);
            for (int step = 0; step < steps; step++) for (int lane = 0; lane < width; lane++) {
                var pos = new BlockPos(x, y, z).relative(up, step).relative(side, lane).above(step);
                blocks.add(new Placement(pos, state));
                for (int air = 1; air <= 3; air++) blocks.add(new Placement(pos.above(air), Blocks.AIR.defaultBlockState()));
            }
            return this;
        }

        public Builder slab(int x, int y, int z) {
            blocks.add(new Placement(new BlockPos(x, y, z), Blocks.SMOOTH_STONE_SLAB.defaultBlockState()));
            return this;
        }

        /** A ladder occupying feet heights {@code [y1, y2)}, climbed while facing away from {@code facing}; its support is added. */
        public Builder ladder(int x, int z, int y1, int y2, Direction facing) {
            var state = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, facing);
            for (int y = y1; y < y2; y++) {
                var pos = new BlockPos(x, y, z);
                blocks.add(new Placement(pos.relative(facing.getOpposite()), Blocks.STONE_BRICKS.defaultBlockState()));
                blocks.add(new Placement(pos, state));
            }
            return this;
        }

        /** A two-block oak door; {@code id} names it so a scenario can lock it through the navigation access overlay. */
        public Builder door(String id, int x, int y, int z, Direction facing, boolean open) {
            var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing).setValue(DoorBlock.OPEN, open);
            var pos = new BlockPos(x, y, z);
            blocks.add(new Placement(pos, lower));
            blocks.add(new Placement(pos.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER)));
            doors.put(id, Set.of(pos, pos.above()));
            return this;
        }

        public Builder point(String id, double x, double y, double z) {
            if (points.putIfAbsent(id, new Point(id, new Vec3(x, y, z))) != null) throw new IllegalArgumentException("Duplicate point " + id);
            return this;
        }

        public Vec3 position(String point) { return points.get(point).local(); }

        public Builder link(String from, String to, Vec3... waypoints) { return link(from, to, true, waypoints); }

        public Builder oneWay(String from, String to, Vec3... waypoints) { return link(from, to, false, waypoints); }

        private Builder link(String from, String to, boolean twoWay, Vec3... waypoints) {
            if (!points.containsKey(from) || !points.containsKey(to)) throw new IllegalArgumentException("Unknown link point " + from + "-" + to);
            links.add(new Link(from, to, twoWay, List.of(waypoints)));
            return this;
        }

        /** Links consecutive points, for example {@code chain("a", "b", "c")} adds a-b and b-c. */
        public Builder chain(String... ids) {
            for (int index = 1; index < ids.length; index++) link(ids[index - 1], ids[index]);
            return this;
        }

        public Builder marker(String id, MarkerKind kind, double x, double y, double z, double radius, String... approaches) {
            for (var approach : approaches) if (!points.containsKey(approach)) throw new IllegalArgumentException("Unknown approach " + approach);
            if (markers.putIfAbsent(id, new Marker(id, kind, new Vec3(x, y, z), radius, List.of(approaches))) != null)
                throw new IllegalArgumentException("Duplicate marker " + id);
            return this;
        }

        public NavigationScene build() {
            return new NavigationScene(name, List.copyOf(blocks), Collections.unmodifiableMap(new LinkedHashMap<>(points)), List.copyOf(links),
                Collections.unmodifiableMap(new LinkedHashMap<>(markers)), Collections.unmodifiableMap(new LinkedHashMap<>(doors)));
        }
    }
}
