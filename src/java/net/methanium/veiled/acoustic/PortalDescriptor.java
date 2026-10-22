package net.methanium.veiled.acoustic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.Objects;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public record PortalDescriptor(BlockPos position, PortalKind kind, Direction referenceFace, AcousticMedium medium,
        DoubleBlockHalf doorHalf, Classification classification) {
    public enum Classification { BOUNDARY, DECORATIVE }

    public PortalDescriptor(BlockPos position, PortalKind kind, Direction referenceFace, AcousticMedium medium,
            DoubleBlockHalf doorHalf) {
        this(position, kind, referenceFace, medium, doorHalf, Classification.BOUNDARY);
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
                state.getValue(DoorBlock.HALF));
            case FENCE_GATE -> new PortalDescriptor(pos, kind, state.getValue(FenceGateBlock.FACING), AcousticMedium.AIR);
            case TRAPDOOR -> new PortalDescriptor(pos, kind, TrapdoorGeometry.blockedFace(state), TrapdoorGeometry.medium(state));
        };
    }
}
