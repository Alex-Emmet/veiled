package net.methanium.veiled.fixtures;

import java.io.IOException;
import java.util.HashMap;
import java.util.stream.Stream;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.StagedNavigationArtifact;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;

public final class NavigationFloors {
    private NavigationFloors() {}

    /** Compiles directions for the map as if a small stone floor lay below its spawn and each destination. */
    public static StagedNavigationArtifact stage(NavigationArtifactStore store, MapDefinition map) throws IOException {
        var sections = new HashMap<Long, PalettedContainer<BlockState>>();
        var targets = Stream.concat(Stream.of(map.daySpawn()),
            LegacySourceReader.destinations(map).stream().map(destination -> destination.target()));
        for (var target : targets.toList()) {
            var floor = BlockPos.containing(target.x(), target.y() - .5, target.z());
            for (var pos : BlockPos.betweenClosed(floor.offset(-2, 0, -2), floor.offset(2, 0, 2))) {
                // Sections that were not captured count as solid.
                for (int above = 8; above >= 0; above -= 8) sections.computeIfAbsent(SectionPos.asLong(pos.above(above)),
                    ignored -> new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)));
                sections.get(SectionPos.asLong(pos)).set(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, Blocks.STONE.defaultBlockState());
            }
        }
        var captured = new HashMap<Long, AcousticSectionSnapshot>();
        sections.forEach((key, states) -> captured.put(key, new AcousticSectionSnapshot(states)));
        return store.prepare(new CapturedMapGeometry(map, captured), null, pos -> null, () -> {});
    }
}
