package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Worker-local shape memoization over detached palettes, with a fixed standing-player profile. */
public final class NavigationCollisionSnapshot implements WorldCollisionAdapter {
    private record Cell(List<AABB> shapes, boolean hazardous) {}
    private static final Cell EMPTY = new Cell(List.of(), false);
    private final CapturedMapGeometry geometry;
    private final Map<Long, Cell> cells = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    public NavigationCollisionSnapshot(CapturedMapGeometry geometry) { this.geometry = geometry; }
    List<AABB> supportShapes(BlockPos pos) { return cell(pos).shapes(); }
    @Override public boolean loaded(AABB box) {
        var area = geometry.definition().playArea();
        return box.minY >= geometry.getMinY() && box.maxY < geometry.getMinY() + geometry.getHeight()
            && area.contains(box.minX, box.minZ) && area.contains(box.maxX, box.maxZ)
            && area.contains(box.minX, box.maxZ) && area.contains(box.maxX, box.minZ);
    }
    private Cell cell(BlockPos pos) {
        return cells.computeIfAbsent(pos.asLong(), ignored -> {
            var state = geometry.getBlockState(pos);
            var kind = NavigationBlockPolicy.classify(geometry, pos, state);
            boolean hazardous = kind == NavigationBlockPolicy.Kind.HAZARD;
            boolean door = kind == NavigationBlockPolicy.Kind.DOOR;
            boolean trapdoor = kind == NavigationBlockPolicy.Kind.TRAPDOOR;
            if (kind == NavigationBlockPolicy.Kind.AIR || kind == NavigationBlockPolicy.Kind.CARPET
                    || kind == NavigationBlockPolicy.Kind.LADDER) return EMPTY;
            if (door) state = state.setValue(DoorBlock.OPEN, true);
            if (trapdoor && state.is(BlockTags.WOODEN_TRAPDOORS)) {
                if (!state.getValue(TrapDoorBlock.OPEN)) state = state.setValue(TrapDoorBlock.OPEN, true);
            }
            var shapes = hazardous ? List.of(new AABB(pos)) : state.getCollisionShape(geometry, pos, CollisionContext.empty())
                .toAabbs().stream().map(box -> box.move(pos)).toList();
            return new Cell(shapes, hazardous);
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
    @Override public boolean climbable(Vec3 feet) {
        for (var pos : BlockPos.betweenClosed(BlockPos.containing(feet.x - .00001, feet.y - .00001, feet.z - .00001),
                BlockPos.containing(feet))) {
            if (NavigationBlockPolicy.climbable(geometry.getBlockState(pos), geometry.getBlockState(pos.below()))) return true;
        }
        return false;
    }
    private Iterable<BlockPos> positions(AABB box, int padding) {
        return BlockPos.betweenClosed((int) Math.floor(box.minX) - padding, (int) Math.floor(box.minY) - padding,
            (int) Math.floor(box.minZ) - padding, (int) Math.floor(box.maxX) + padding,
            (int) Math.floor(box.maxY) + padding, (int) Math.floor(box.maxZ) + padding);
    }
}
