package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.Map;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.CapturedAcousticSections;
import net.methanium.veiled.map.model.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/** Snapshot-backed BlockGetter. Shape queries cannot load chunks or access a ServerLevel. */
public record CapturedMapGeometry(MapDefinition definition, Map<Long, AcousticSectionSnapshot> sections) implements BlockGetter {
    public CapturedMapGeometry {
        if (!(sections instanceof CapturedAcousticSections)) sections = Map.copyOf(sections);
    }
    @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
    @Override public BlockState getBlockState(BlockPos pos) {
        var state = rawState(pos);
        if (state.is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER)) return Blocks.AIR.defaultBlockState();
        return state;
    }
    BlockState rawState(BlockPos pos) {
        var section = sections.get(SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
        if (section == null) return Blocks.BEDROCK.defaultBlockState();
        return section.stateAt(pos.getX(), pos.getY(), pos.getZ());
    }
    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    @Override public int getMinY() { return definition.verticalBounds().minY(); }
    @Override public int getHeight() { return definition.verticalBounds().maxY() - getMinY() + 1; }
}
