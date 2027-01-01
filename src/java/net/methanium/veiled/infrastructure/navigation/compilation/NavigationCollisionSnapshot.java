package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Worker-local shape memoization over detached palettes, with a fixed standing-player profile. */
public final class NavigationCollisionSnapshot implements WorldCollisionAdapter {
    private record Cell(List<AABB> shapes, boolean hazardous, boolean water) {}
    private static final Cell EMPTY = new Cell(List.of(), false, false);
    private static final Cell WATER = new Cell(List.of(), false, true);
    private final CapturedMapGeometry geometry;
    private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
    public NavigationCollisionSnapshot(CapturedMapGeometry geometry) { this.geometry = geometry; }
    List<AABB> supportShapes(BlockPos pos) { return cell(pos).shapes(); }
    @Override public boolean loaded(AABB box) {
        var area = geometry.definition().playArea();
        return box.minY >= geometry.getMinY() && box.maxY < geometry.getMinY() + geometry.getHeight()
            && area.contains(box.minX, box.minZ) && area.contains(box.maxX, box.maxZ)
            && area.contains(box.minX, box.maxZ) && area.contains(box.maxX, box.minZ);
    }
    private Cell cell(BlockPos pos) {
        var known = cells.get(pos.asLong());
        if (known == null) cells.put(pos.asLong(), known = read(pos));
        return known;
    }
    private Cell read(BlockPos pos) {
        var state = geometry.getBlockState(pos);
        var kind = NavigationBlockPolicy.classify(geometry, pos, state);
        boolean water = NavigationBlockPolicy.shallow(geometry, pos, state);
        if (kind == NavigationBlockPolicy.Kind.AIR || kind == NavigationBlockPolicy.Kind.CARPET
                || kind == NavigationBlockPolicy.Kind.LADDER) return water ? WATER : EMPTY;
        return new Cell(NavigationBlockPolicy.collisionBoxes(geometry, pos, state, kind),
            kind == NavigationBlockPolicy.Kind.HAZARD, water);
    }
    @Override public List<AABB> collisions(AABB box) {
        var result = new ArrayList<AABB>();
        for (var pos : WorldCollisionAdapter.collisionCells(box))
            for (var shape : cell(pos).shapes()) if (shape.intersects(box)) result.add(shape);
        return result;
    }
    @Override public boolean safeSupport(AABB box) {
        for (var pos : BlockPos.betweenClosed(box)) if (cell(pos).hazardous()) return false;
        return true;
    }
    @Override public boolean water(BlockPos pos) { return cell(pos).water(); }
    @Override public boolean climbable(Vec3 feet) {
        for (var pos : BlockPos.betweenClosed(BlockPos.containing(feet.x - .00001, feet.y - .00001, feet.z - .00001),
                BlockPos.containing(feet))) {
            if (NavigationBlockPolicy.climbable(geometry.getBlockState(pos), geometry.getBlockState(pos.below()))) return true;
        }
        return false;
    }
}
