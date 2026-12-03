package net.methanium.veiled.spatial.portal;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public record PortalInteractionRule(BlockPos lowerPosition, Direction exterior, Direction closedPanelFace,
        boolean ownerOverride, boolean interiorRoomOwned, boolean exteriorRoomOwned, boolean breached) {
    public PortalInteractionRule {
        lowerPosition = lowerPosition.immutable();
        if (exterior == null || closedPanelFace == null || !exterior.getAxis().isHorizontal()
                || !closedPanelFace.getAxis().isHorizontal() || exterior.getAxis() != closedPanelFace.getAxis())
            throw new IllegalArgumentException("Invalid door interaction rule");
    }
}
