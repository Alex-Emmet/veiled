package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.minecraft.core.Direction;

public record FaceMask(int bits) {
    private static final int ALL_BITS = (1 << Direction.values().length) - 1;
    public static final FaceMask NONE = new FaceMask(0);
    public static final FaceMask ALL = new FaceMask(ALL_BITS);

    public FaceMask {
        if ((bits & ~ALL_BITS) != 0) throw new IllegalArgumentException("Invalid face mask");
    }

    public static FaceMask blocking(Direction direction) {
        return new FaceMask(1 << direction.get3DDataValue());
    }

    public boolean blocks(Direction direction) {
        return (bits & (1 << direction.get3DDataValue())) != 0;
    }
}
