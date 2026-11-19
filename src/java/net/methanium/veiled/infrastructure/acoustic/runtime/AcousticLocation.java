package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.minecraft.core.BlockPos;

public record AcousticLocation(BlockPos pos, AcousticMedium medium) {
    public AcousticLocation { pos = pos.immutable(); }
}
