package net.methanium.veiled.client.navigation;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Client-thread view of the blocks around a route. Remembers what it read so later changes can be detected. */
final class ClientDisplayTerrain implements WorldCollisionAdapter {
    private record Cell(List<AABB> boxes, boolean hazard, boolean door, boolean ladder) {}

    private static final Comparator<AABB> BOX_ORDER = Comparator.comparingDouble((AABB box) -> box.minX)
        .thenComparingDouble(box -> box.minY).thenComparingDouble(box -> box.minZ)
        .thenComparingDouble(box -> box.maxX).thenComparingDouble(box -> box.maxY).thenComparingDouble(box -> box.maxZ);

    private final ClientLevel level;
    private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
    private final Set<ChunkPos> chunks = new HashSet<>();

    ClientDisplayTerrain(ClientLevel level) { this.level = level; }

    boolean covers(ChunkPos pos) { return chunks.contains(pos); }

    DisplayTerrain checks(CompiledMovementPlan boundary, WalkField field) {
        return new DisplayTerrain(this, pos -> cell(pos).door(), boundary, field::house);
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

    @Override public boolean climbable(Vec3 feet) {
        for (var pos : BlockPos.betweenClosed(BlockPos.containing(feet.x - .00001, feet.y - .00001, feet.z - .00001),
                BlockPos.containing(feet))) if (cell(pos).ladder()) return true;
        return false;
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
        return new Cell(boxes(pos, state, kind),
            kind == NavigationBlockPolicy.Kind.HAZARD,
            kind == NavigationBlockPolicy.Kind.DOOR || state.is(BlockTags.WOODEN_TRAPDOORS),
            NavigationBlockPolicy.climbable(state, level.getBlockState(pos.below())));
    }

    // Doors players can open count as open.
    private List<AABB> boxes(BlockPos pos, BlockState state, NavigationBlockPolicy.Kind kind) {
        return switch (kind) {
            case AIR, CARPET, LADDER -> List.of();
            case HAZARD -> List.of(new AABB(pos));
            default -> {
                if (kind == NavigationBlockPolicy.Kind.DOOR) state = state.setValue(DoorBlock.OPEN, true);
                if (kind == NavigationBlockPolicy.Kind.TRAPDOOR && state.is(BlockTags.WOODEN_TRAPDOORS))
                    state = state.setValue(TrapDoorBlock.OPEN, true);
                var origin = pos.immutable();
                yield state.getCollisionShape(level, origin, CollisionContext.empty()).toAabbs().stream()
                    .map(box -> box.move(origin)).distinct().sorted(BOX_ORDER).toList();
            }
        };
    }
}
