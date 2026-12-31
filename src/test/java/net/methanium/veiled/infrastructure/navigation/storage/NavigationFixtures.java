package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.AABB;

public final class NavigationFixtures {
    private NavigationFixtures() {}

    /** Compiles the map with a small stone floor below each of its destinations. */
    public static StagedNavigationArtifact stage(NavigationArtifactStore store, MapDefinition map) throws IOException {
        AcousticClassifierTest.loadActualClassificationTags();
        var sections = new HashMap<Long, PalettedContainer<BlockState>>();
        for (var target : Stream.concat(Stream.ofNullable(map.daySpawn()), LegacySourceReader.destinations(map).stream().map(destination -> destination.target())).toList()) {
            var floor = BlockPos.containing(target.x(), target.y() - .5, target.z());
            for (var pos : BlockPos.betweenClosed(floor.offset(-2, 0, -2), floor.offset(2, 0, 2))) {
                // Sections that were not captured count as solid.
                for (int above = 8; above >= 0; above -= 8) sections.computeIfAbsent(SectionPos.asLong(pos.above(above)),
                    ignored -> new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)));
                sections.get(SectionPos.asLong(pos)).set(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, Blocks.STONE.defaultBlockState());
            }
        }
        var snapshot = new HashMap<Long, AcousticSectionSnapshot>();
        sections.forEach((key, states) -> snapshot.put(key, new AcousticSectionSnapshot(states)));
        return store.prepare(new CapturedMapGeometry(map, snapshot), null, pos -> null, () -> {});
    }

    /** A world made of boxes that is loaded only in these chunks. */
    public record BoxWorld(List<AABB> boxes, Set<Long> loadedChunks) implements WorldCollisionAdapter {
        public BoxWorld(List<AABB> boxes) { this(boxes, chunks(boxes)); }

        private static Set<Long> chunks(List<AABB> boxes) {
            var chunks = new HashSet<Long>();
            for (var box : boxes) for (int x = (int) Math.floor(box.minX) >> 4; x <= (int) Math.floor(box.maxX) >> 4; x++)
                for (int z = (int) Math.floor(box.minZ) >> 4; z <= (int) Math.floor(box.maxZ) >> 4; z++) chunks.add(ChunkPos.pack(x, z));
            return chunks;
        }

        @Override public boolean loaded(AABB bounds) {
            for (int x = (int) Math.floor(bounds.minX) >> 4; x <= (int) Math.floor(bounds.maxX) >> 4; x++)
                for (int z = (int) Math.floor(bounds.minZ) >> 4; z <= (int) Math.floor(bounds.maxZ) >> 4; z++)
                    if (!loadedChunks.contains(ChunkPos.pack(x, z))) return false;
            return true;
        }

        @Override public List<AABB> collisions(AABB bounds) { return boxes.stream().filter(bounds::intersects).toList(); }
    }
}
