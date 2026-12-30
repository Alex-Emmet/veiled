package net.methanium.veiled.client.navigation;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Client-thread view of the blocks around a route. Remembers what it read so later changes can be detected. */
final class ClientDisplayTerrain implements WorldCollisionAdapter {
    private record Cell(List<AABB> boxes, boolean hazard, boolean door) {}

    private final ClientLevel level;
    private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
    private final Set<ChunkPos> chunks = new HashSet<>();

    ClientDisplayTerrain(ClientLevel level) { this.level = level; }

    boolean covers(ChunkPos pos) { return chunks.contains(pos); }

    DisplayTerrain checks(CompiledMovementPlan boundary) {
        // The client does not know which areas belong to other players.
        return new DisplayTerrain(this, pos -> cell(pos).door(), boundary, List.of());
    }

    boolean changed(BlockPos pos) {
        var seen = cells.get(pos.asLong());
        return seen != null && !seen.equals(read(pos));
    }

    @Override public boolean loaded(AABB bounds) {
        boolean loaded = true;
        for (int x = (int) Math.floor(bounds.minX) >> 4; x <= (int) Math.floor(bounds.maxX) >> 4; x++) {
            for (int z = (int) Math.floor(bounds.minZ) >> 4; z <= (int) Math.floor(bounds.maxZ) >> 4; z++) {
                chunks.add(new ChunkPos(x, z));
                loaded &= level.hasChunk(x, z);
            }
        }
        return loaded;
    }

    @Override public List<AABB> collisions(AABB bounds) {
        var result = new ArrayList<AABB>();
        // Fences and walls reach into the cell above them.
        for (var pos : BlockPos.betweenClosed(bounds.expandTowards(0, -1, 0)))
            for (var box : cell(pos).boxes()) if (box.intersects(bounds)) result.add(box);
        return result;
    }

    @Override public boolean safeSupport(AABB bounds) {
        for (var pos : BlockPos.betweenClosed(bounds)) if (cell(pos).hazard()) return false;
        return true;
    }

    /** Whether nothing solid lies between two points. Doors count as open. */
    boolean open(Vec3 from, Vec3 to) {
        return BlockGetter.traverseBlocks(from, to, this, (terrain, pos) ->
            terrain.hits(pos, from, to) || terrain.hits(pos.below(), from, to) ? false : null, terrain -> true);
    }

    private boolean hits(BlockPos pos, Vec3 from, Vec3 to) {
        for (var box : cell(pos).boxes())
            if (box.contains(from) || box.contains(to) || box.clip(from, to).isPresent()) return true;
        return false;
    }

    private Cell cell(BlockPos pos) {
        chunks.add(new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4));
        long key = pos.asLong();
        var known = cells.get(key);
        if (known == null) cells.put(key, known = read(pos));
        return known;
    }

    private Cell read(BlockPos pos) {
        var state = level.getBlockState(pos);
        var kind = NavigationBlockPolicy.classify(level, pos, state);
        return new Cell(ClientNavigationObstacleTracker.CollisionSample.boxes(level, pos, state),
            kind == NavigationBlockPolicy.Kind.HAZARD,
            kind == NavigationBlockPolicy.Kind.DOOR || state.is(BlockTags.WOODEN_TRAPDOORS));
    }
}
