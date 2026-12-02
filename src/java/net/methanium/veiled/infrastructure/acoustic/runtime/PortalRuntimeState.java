package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;

import java.util.Objects;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public record PortalRuntimeState(boolean valid, FaceMask blockedFaces, AcousticMedium medium) {
    private static final PortalRuntimeState INVALID = new PortalRuntimeState(false, FaceMask.ALL, AcousticMedium.AIR);

    public PortalRuntimeState {
        Objects.requireNonNull(blockedFaces);
        Objects.requireNonNull(medium);
    }

    public static PortalRuntimeState invalid() {
        return INVALID;
    }

    public static PortalRuntimeState read(PortalDescriptor descriptor, BlockState state) {
        if (AcousticClassifier.portalKind(state) != descriptor.kind()) return invalid();
        if (descriptor.kind() == PortalKind.TRAPDOOR)
            return new PortalRuntimeState(true, TrapdoorGeometry.blockedFaces(state), TrapdoorGeometry.medium(state));
        if (descriptor.kind() == PortalKind.DOOR) {
            try {
                return new PortalRuntimeState(true, FaceMask.blocking(DoorGeometry.currentPanelFace(state)), AcousticMedium.AIR);
            } catch (IllegalArgumentException malformed) {
                return invalid();
            }
        }
        boolean open = state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN);
        return new PortalRuntimeState(true, open ? FaceMask.NONE : FaceMask.ALL, AcousticMedium.AIR);
    }
}
