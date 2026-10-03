package net.methanium.veiled.acoustic;

import java.util.Map;
import net.minecraft.core.BlockPos;

public record AcousticDistanceField(Map<Long, Integer> distances) {
    public AcousticDistanceField { distances = Map.copyOf(distances); }
    public int costAt(BlockPos pos) { return distances.getOrDefault(pos.asLong(), AcousticConstants.IMPASSABLE); }
}
