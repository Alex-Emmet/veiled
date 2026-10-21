package net.methanium.veiled.map.validation;

import net.minecraft.core.BlockPos;

public record IssueLocation(int x, int y, int z) {
    public static IssueLocation from(BlockPos pos) {
        return new IssueLocation(pos.getX(), pos.getY(), pos.getZ());
    }

    public BlockPos toBlockPos() { return new BlockPos(x, y, z); }
}
