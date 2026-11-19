package net.methanium.veiled.infrastructure.acoustic.geometry;

import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class RuntimeAcousticGeometry {
    private RuntimeAcousticGeometry() {}

    public static AcousticTopology refresh(AcousticTopology original, AcousticTopology current, Set<BlockPos> changes,
            Function<BlockPos, BlockState> stateAt) {
        var grid = current.grid().mutableCopy();
        var descriptors = new java.util.ArrayList<>(current.portals());
        var classifier = new AcousticClassifier();
        for (var pos : changes) {
            var state = stateAt.apply(pos);
            var type = classifier.classify(state);
            grid.set(grid.index(pos), type);
            descriptors.removeIf(portal -> portal.position().equals(pos));
            if (type == AcousticCellType.PORTAL) descriptors.add(PortalDescriptor.capture(pos, state));
        }
        return original.withRuntimeGeometry(grid, descriptors);
    }
}
