package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;

import java.util.Map;
import net.minecraft.core.BlockPos;

public record AcousticDistanceField(Map<Long, Integer> distances) {
    public AcousticDistanceField { distances = Map.copyOf(distances); }
    public int costAt(BlockPos pos) { return distances.getOrDefault(pos.asLong(), AcousticConstants.IMPASSABLE); }
}
