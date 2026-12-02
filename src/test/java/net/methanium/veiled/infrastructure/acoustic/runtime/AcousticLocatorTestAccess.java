package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

public final class AcousticLocatorTestAccess {
    private AcousticLocatorTestAccess() {}

    public static AcousticRoomId physicalOverlapRoom(AcousticPlayerLocator locator, AABB box,
            AcousticMedium medium, AcousticMode mode) {
        return locator.physicalOverlapRoom(box, medium, mode);
    }

    public static double overlapVolume(AABB box, BlockPos cell) {
        return AcousticPlayerLocator.overlapVolume(box, cell);
    }
}
