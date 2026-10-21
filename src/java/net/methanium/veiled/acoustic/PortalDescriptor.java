package net.methanium.veiled.acoustic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.Objects;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;

public record PortalDescriptor(BlockPos position, PortalKind kind, Direction referenceFace, AcousticMedium medium) {
    public PortalDescriptor {
        position = position.immutable();
        Objects.requireNonNull(kind);
        Objects.requireNonNull(referenceFace);
        Objects.requireNonNull(medium);
        if (kind != PortalKind.TRAPDOOR && (!referenceFace.getAxis().isHorizontal() || medium != AcousticMedium.AIR))
            throw new IllegalArgumentException("Doors and gates require a horizontal face and air medium");
    }

    public static PortalDescriptor capture(BlockPos pos, BlockState state) {
        PortalKind kind = AcousticClassifier.portalKind(state);
        if (kind == null) throw new IllegalArgumentException("Not an acoustic portal");
        return switch (kind) {
            case DOOR -> new PortalDescriptor(pos, kind, state.getValue(DoorBlock.FACING), AcousticMedium.AIR);
            case FENCE_GATE -> new PortalDescriptor(pos, kind, state.getValue(FenceGateBlock.FACING), AcousticMedium.AIR);
            case TRAPDOOR -> new PortalDescriptor(pos, kind, TrapdoorGeometry.blockedFace(state), TrapdoorGeometry.medium(state));
        };
    }
}
