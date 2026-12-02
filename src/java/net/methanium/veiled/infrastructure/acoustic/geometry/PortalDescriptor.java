package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.Objects;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public record PortalDescriptor(BlockPos position, PortalKind kind, Direction referenceFace, AcousticMedium medium,
        DoubleBlockHalf doorHalf, Classification classification, Direction closedPanelFace) {
    public enum Classification { BOUNDARY, DECORATIVE }

    public PortalDescriptor(BlockPos position, PortalKind kind, Direction referenceFace, AcousticMedium medium,
            DoubleBlockHalf doorHalf) {
        this(position, kind, referenceFace, medium, doorHalf, Classification.BOUNDARY,
            kind == PortalKind.DOOR ? referenceFace : null);
    }

    public PortalDescriptor(BlockPos position, PortalKind kind, Direction referenceFace, AcousticMedium medium,
            DoubleBlockHalf doorHalf, Classification classification) {
        this(position, kind, referenceFace, medium, doorHalf, classification,
            kind == PortalKind.DOOR ? referenceFace : null);
    }

    public PortalDescriptor(BlockPos position, PortalKind kind, Direction referenceFace, AcousticMedium medium) {
        this(position, kind, referenceFace, medium, null);
    }
    public PortalDescriptor {
        position = position.immutable();
        Objects.requireNonNull(kind);
        Objects.requireNonNull(referenceFace);
        Objects.requireNonNull(medium);
        Objects.requireNonNull(classification);
        if (kind == PortalKind.DOOR) {
            Objects.requireNonNull(closedPanelFace, "Door requires a closed panel face");
            if (!closedPanelFace.getAxis().isHorizontal()) throw new IllegalArgumentException("Door panel must be horizontal");
        } else if (closedPanelFace != null) throw new IllegalArgumentException("Only doors have a closed panel face");
        if (doorHalf != null && kind != PortalKind.DOOR) throw new IllegalArgumentException("Only doors have halves");
        if (kind != PortalKind.TRAPDOOR && (!referenceFace.getAxis().isHorizontal() || medium != AcousticMedium.AIR))
            throw new IllegalArgumentException("Doors and gates require a horizontal face and air medium");
    }

    public boolean decorative() { return classification == Classification.DECORATIVE; }

    public static PortalDescriptor capture(BlockPos pos, BlockState state) {
        PortalKind kind = AcousticClassifier.portalKind(state);
        if (kind == null) throw new IllegalArgumentException("Not an acoustic portal");
        return switch (kind) {
            case DOOR -> new PortalDescriptor(pos, kind, state.getValue(DoorBlock.FACING), AcousticMedium.AIR,
                state.getValue(DoorBlock.HALF), Classification.BOUNDARY, DoorGeometry.closedPanelFace(state));
            case FENCE_GATE -> new PortalDescriptor(pos, kind, state.getValue(FenceGateBlock.FACING), AcousticMedium.AIR);
            case TRAPDOOR -> new PortalDescriptor(pos, kind, TrapdoorGeometry.blockedFace(state), TrapdoorGeometry.medium(state));
        };
    }
}
