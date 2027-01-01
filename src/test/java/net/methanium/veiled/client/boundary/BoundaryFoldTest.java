package net.methanium.veiled.client.boundary;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.MinecraftTestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

class BoundaryFoldTest extends MinecraftTestBootstrap {
    private static final int STRIDE = BoundaryMeshCache.FLOATS_PER_VERTEX;

    @Test
    void curvesOntoTheGroundOnTheCameraSideOnly() {
        for (boolean left : new boolean[] {true, false}) {
            var vertices = build(new Terrain(), List.of(wall(0, .5, 4, .5, 0)), left);
            double farthest = 0;
            for (int i = 0; i < vertices.length; i += STRIDE) {
                double away = (vertices[i + 2] - .5) * (left ? 1 : -1);
                assertTrue(away > -1e-5 && away < BoundaryFold.WIDTH + 1e-5);
                farthest = Math.max(farthest, away);
                // Nothing of the visible wall is left in the corner the curve cuts off.
                if (vertices[i + 1] > .001 && vertices[i + 1] < .05) assertTrue(away > .05);
            }
            assertEquals(BoundaryFold.WIDTH, farthest, 1e-5);
        }
    }

    @Test
    void neighboringWallsMeetAlongTheirWholeEdge() {
        var terrain = new Terrain();
        terrain.blocks.put(new BlockPos(1, 0, 0), Blocks.STONE.defaultBlockState());
        // The block's side meets the first wall close to the joint, so its curve has to continue on the second.
        var vertices = build(terrain, List.of(wall(-1, .5, .9, .5, 0), wall(.9, .5, 3, .7, 1)), true);
        var first = edge(vertices, 0);
        var second = edge(vertices, 1);
        assertFalse(first.isEmpty());
        for (var point : first) assertTrue(second.stream().anyMatch(other -> Math.abs(other[0] - point[0]) < .01
            && Math.abs(other[1] - point[1]) < .01 && Math.abs(other[2] - point[2]) < .01), () -> Arrays.toString(point));
    }

    @Test
    void curveStaysOnANarrowLedge() {
        // The ledge ends .1 blocks from the wall.
        var terrain = new Terrain();
        for (int x = -1; x < 5; x++) terrain.blocks.put(new BlockPos(x, 0, 0), Blocks.STONE.defaultBlockState());
        var vertices = build(terrain, List.of(wall(0, .9, 4, .9, 0)), true);
        for (int i = 0; i < vertices.length; i += STRIDE)
            if (vertices[i + 1] > .99) assertTrue(vertices[i + 2] < 1.001);
    }

    // Points of the bent part of a wall on the joint at x = .9, told apart by texture coordinates.
    private static List<double[]> edge(float[] vertices, int wall) {
        double size = Math.hypot(2.1, .2), miterX = 1 + 2.1 / size, miterZ = .2 / size;
        var points = new ArrayList<double[]>();
        for (int quad = 0; quad < vertices.length; quad += 4 * STRIDE) {
            double u = 0;
            for (int i = quad; i < quad + 4 * STRIDE; i += STRIDE) u += vertices[i + 5] / 4;
            if (Math.round(u) != wall) continue;
            for (int i = quad; i < quad + 4 * STRIDE; i += STRIDE) {
                double x = vertices[i], y = vertices[i + 1], z = vertices[i + 2], fade = vertices[i + 7];
                if (fade > 0 && fade < .6 && y > .01 && Math.abs((x - .9) * miterX + (z - .5) * miterZ) < 1e-3) points.add(new double[] {x, y, z});
            }
        }
        return points;
    }

    private static float[] build(Terrain terrain, List<BoundaryContour.Wall> walls, boolean left) {
        var sides = new BitSet();
        if (left) sides.set(0, walls.size());
        return BoundaryFold.build(terrain, walls, sides, List.of(new AABB(-4, -2, -4, 8, 4, 4)), -1, 3, 2, 0, 0, 0).vertices();
    }

    // The far distance carries the wall's number.
    private static BoundaryContour.Wall wall(double ax, double az, double bx, double bz, int id) {
        return new BoundaryContour.Wall(ax, az, bx, bz, 0, (float) Math.hypot(bx - ax, bz - az) / 2, id, 0);
    }

    /** Stone below height 0. */
    private static final class Terrain implements BlockGetter {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();

        @Override public BlockEntity getBlockEntity(BlockPos position) { return null; }

        @Override public BlockState getBlockState(BlockPos position) {
            return blocks.getOrDefault(position.immutable(), (position.getY() < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }

        @Override public FluidState getFluidState(BlockPos position) { return getBlockState(position).getFluidState(); }
        @Override public int getHeight() { return 384; }
        @Override public int getMinY() { return -64; }
    }
}
