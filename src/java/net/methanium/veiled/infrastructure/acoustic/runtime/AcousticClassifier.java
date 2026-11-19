package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.block.VeiledBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class AcousticClassifier {
    public static final TagKey<Block> AIR = TagKey.create(Registries.BLOCK, Veiled.id("acoustic_air"));
    public static final TagKey<Block> SOLID = TagKey.create(Registries.BLOCK, Veiled.id("acoustic_solid"));
    public static final TagKey<Block> WATER = TagKey.create(Registries.BLOCK, Veiled.id("acoustic_water"));

    public AcousticCellType classify(ServerLevel level, BlockPos pos) { return classify(level.getBlockState(pos)); }

    public AcousticCellType classify(BlockState state) {
        if (state.is(VeiledBlocks.ROOM_BORDER)) return AcousticCellType.ROOM_BORDER;
        if (state.getBlock() instanceof FenceGateBlock) return AcousticCellType.AIR;
        if (portalKind(state) != null) return AcousticCellType.PORTAL;
        if (state.is(SOLID)) return AcousticCellType.SOLID;
        if (state.is(AIR)) return state.getFluidState().is(FluidTags.WATER) ? AcousticCellType.WATER : AcousticCellType.AIR;
        if (state.isAir()) return AcousticCellType.AIR;
        if (state.is(WATER)) return AcousticCellType.WATER;
        return AcousticCellType.SOLID;
    }

    public static PortalKind portalKind(BlockState state) {
        if (state.getBlock() instanceof DoorBlock) return PortalKind.DOOR;
        if (state.getBlock() instanceof TrapDoorBlock) return PortalKind.TRAPDOOR;
        return null;
    }
}
