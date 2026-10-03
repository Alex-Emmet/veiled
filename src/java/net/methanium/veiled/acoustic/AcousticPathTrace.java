package net.methanium.veiled.acoustic;

import java.util.List;
import net.minecraft.core.BlockPos;

public record AcousticPathTrace(int cost, List<BlockPos> path) {
    public AcousticPathTrace { path = List.copyOf(path); }
    public boolean reachable() { return cost != AcousticConstants.IMPASSABLE; }
    public static AcousticPathTrace blocked() { return new AcousticPathTrace(AcousticConstants.IMPASSABLE, List.of()); }
}
