package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;

import net.minecraft.world.level.block.state.BlockState;

public final class AcousticMutationImpact {
    public enum Impact { NONE, PORTAL_STATE, GEOMETRY }

    private static final AcousticClassifier CLASSIFIER = new AcousticClassifier();

    private AcousticMutationImpact() {}

    public static Impact classify(BlockState before, BlockState after) {
        if (before.equals(after)) return Impact.NONE;
        var oldType = CLASSIFIER.classify(before);
        var newType = CLASSIFIER.classify(after);
        if (oldType != newType) return Impact.GEOMETRY;
        if (oldType != AcousticCellType.PORTAL) return Impact.NONE;
        return before.getBlock() == after.getBlock() ? Impact.PORTAL_STATE : Impact.GEOMETRY;
    }
}
