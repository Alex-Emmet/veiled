package net.methanium.veiled.navigation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Worker-local shape memoization over detached palettes, with a fixed standing-player profile. */
final class NavigationCollisionSnapshot implements WorldCollisionAdapter {
    private record Cell(List<AABB> shapes, boolean hazardous, boolean door) {}
    private static final Cell EMPTY = new Cell(List.of(), false, false);
    private final CapturedMapGeometry geometry;
    private final Map<Long, Cell> cells = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    NavigationCollisionSnapshot(CapturedMapGeometry geometry) { this.geometry = geometry; }
    List<AABB> supportShapes(BlockPos pos) { return cell(pos).shapes(); }
    int cacheEntries() { return cells.size(); }
    @Override public boolean loaded(AABB box) {
        var area = geometry.definition().playArea();
        return box.minY >= geometry.getMinY() && box.maxY < geometry.getMinY() + geometry.getHeight()
            && area.contains(box.minX, box.minZ) && area.contains(box.maxX, box.maxZ)
            && area.contains(box.minX, box.maxZ) && area.contains(box.maxX, box.minZ);
    }
    private Cell cell(BlockPos pos) {
        if (geometry.getBlockState(pos).isAir()) return EMPTY;
        return cells.computeIfAbsent(pos.asLong(), ignored -> {
            var state = geometry.getBlockState(pos);
            boolean hazardous = geometry.rawState(pos).hasBlockEntity() || !state.getFluidState().isEmpty() || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.POWDER_SNOW);
            boolean door = state.getBlock() instanceof DoorBlock block && block.type().canOpenByHand();
            if (door) state = state.setValue(DoorBlock.OPEN, true);
            var shapes = hazardous ? List.of(new AABB(pos)) : state.getCollisionShape(geometry, pos, CollisionContext.empty())
                .toAabbs().stream().map(box -> box.move(pos)).toList();
            return new Cell(shapes, hazardous, door);
        });
    }
    @Override public List<AABB> collisions(AABB box) {
        var result = new ArrayList<AABB>();
        for (var pos : positions(box, 1)) for (var shape : cell(pos).shapes()) if (shape.intersects(box)) result.add(shape);
        return result;
    }
    @Override public boolean safeSupport(AABB box) {
        for (var pos : positions(box, 0)) if (cell(pos).hazardous()) return false;
        return true;
    }
    List<BlockPos> doors(Vec3 from, List<Vec3> passage) {
        var bounds = new AABB(from, from);
        for (var point : passage) bounds = bounds.minmax(new AABB(point, point));
        bounds = bounds.inflate(.3, 0, .3).expandTowards(0, 1.8, 0);
        var result = new ArrayList<BlockPos>();
        for (var pos : positions(bounds, 0)) if (cell(pos).door()) result.add(pos.immutable());
        return List.copyOf(result);
    }
    private Iterable<BlockPos> positions(AABB box, int padding) {
        return BlockPos.betweenClosed((int) Math.floor(box.minX) - padding, (int) Math.floor(box.minY) - padding,
            (int) Math.floor(box.minZ) - padding, (int) Math.floor(box.maxX) + padding,
            (int) Math.floor(box.maxY) + padding, (int) Math.floor(box.maxZ) + padding);
    }
}
