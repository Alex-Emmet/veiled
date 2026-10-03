package net.methanium.veiled.acoustic;

import net.minecraft.core.BlockPos;

public record PortalDescriptor(BlockPos position, PortalKind kind) {
    public PortalDescriptor { position = position.immutable(); }
}
